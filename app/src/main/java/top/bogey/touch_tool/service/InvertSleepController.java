package top.bogey.touch_tool.service;

import android.app.KeyguardManager;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.system.InvertSleepAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.sensor.InvertDetector;

/**
 * 倒立息屏：每次亮屏都先做一次 ≤400ms 的快判，仍倒立即刻息屏；亮屏期间持续监听，倒立保持一段时间后息屏。
 * 宿主是无障碍服务（锁屏动作与前台场景判定都依赖它），随服务启停挂载/卸载。
 */
public class InvertSleepController implements SensorEventListener {
    private final static String TAG = "倒立息屏";

    // 亮屏快判窗口与确认帧数：两帧都落在倒立带才息屏
    private final static long QUICK_WINDOW = 400;
    private final static int QUICK_HITS = 2;
    // 熔断：窗口内触发次数达到阈值就暂停一段时间，避免异常循环锁屏
    private final static long FUSE_WINDOW = 10_000;
    private final static int FUSE_THRESHOLD = 3;
    private final static long FUSE_PAUSE = 30_000;
    // 传感器首帧可能是 HAL 缓存的旧数据，超过这个时长的帧丢弃
    private final static long SAMPLE_STALE_NS = 300_000_000L;
    // 持续监听的基础确认时长，设置里的「保持一段时间」在此基础上叠加
    private final static long BASE_DWELL = 400;
    // 场景判定缓存，避免每帧都查锁屏状态
    private final static long SCOPE_CACHE = 500;

    private final static int STAGE_IDLE = 0;
    private final static int STAGE_QUICK = 1;
    private final static int STAGE_MONITOR = 2;

    private static volatile InvertSleepController instance;

    private final MainAccessibilityService service;
    private final SensorManager sensorManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private InvertDetector detector = new InvertDetector(30, BASE_DWELL);
    private int stage = STAGE_IDLE;
    private int quickHits;
    private boolean useGravity;
    // 加速度兜底时的低通状态
    private boolean hasFilter;
    private float filterX, filterY, filterZ;

    // 熔断暂停截止时间
    private long pausedUntil;
    private final List<Long> fireTimes = new ArrayList<>();

    private long scopeCheckedAt = -1;
    private boolean scopeAllowed;

    private final Runnable quickTimeout = () -> {
        if (stage == STAGE_QUICK) startMonitor();
    };

    private InvertSleepController(MainAccessibilityService service) {
        this.service = service;
        this.sensorManager = (SensorManager) service.getSystemService(Context.SENSOR_SERVICE);
    }

    // 服务启用时挂载：功能开着且屏幕亮着就立即开始监听
    public static void attach(MainAccessibilityService service) {
        if (service == null) return;
        detach();
        // 归属任务已关闭/删除时不再启动；旧版本没有归属信息也在这里关掉，等下次卡片执行重新绑定
        validateOwner();
        InvertSleepController controller = new InvertSleepController(service);
        instance = controller;
        if (SettingSaver.INVERT_SLEEP_ENABLED.get() && service.isEnabled() && isInteractive(service)) {
            controller.startMonitor();
        }
    }

    // 服务停用时卸载
    public static void detach() {
        InvertSleepController controller = instance;
        instance = null;
        if (controller != null) controller.release();
    }

    /**
     * 校验功能归属：卡片最后一次开启它时记录了顶层任务 id；该任务被关闭、删除，
     * 或任务里的卡片被删掉/开关关闭/不再连接启用的开始卡时，功能随之关闭。
     * 旧版本没有归属信息（owner 为空）时同样关闭，避免功能脱离任务继续生效；下次执行卡片会重新绑定。
     * 任务保存、删除与服务重新挂载时调用。
     */
    public static void validateOwner() {
        if (!SettingSaver.INVERT_SLEEP_ENABLED.get()) return;
        String ownerId = SettingSaver.INVERT_SLEEP_OWNER.get();
        Task owner = (ownerId == null || ownerId.isEmpty()) ? null : TaskSaver.getInstance().getTask(ownerId);
        if (owner != null && owner.isEnable() && hasActiveCard(owner)) return;

        SettingSaver.INVERT_SLEEP_ENABLED.set(false);
        SettingSaver.INVERT_SLEEP_OWNER.set("");
        InvertSleepController controller = instance;
        if (controller != null) controller.stopSensors();
        AppLog.d(TAG, "归属任务已关闭或卡片已失效，停止倒立息屏");
    }

    // 任务里必须还有一张「开关打开 + 挂在启用的开始卡下」的卡片
    private static boolean hasActiveCard(Task task) {
        List<Action> cards = task.getActions(InvertSleepAction.class);
        if (cards.isEmpty()) {
            // 卡片可能在工作子任务里：子任务连线跨任务不易回溯，维持任务级校验
            return hasSubtaskCard(task);
        }
        for (Action action : cards) {
            InvertSleepAction card = (InvertSleepAction) action;
            if (card.isCardEnabled() && linkedFromEnabledStart(card, task)) return true;
        }
        return false;
    }

    private static boolean hasSubtaskCard(Task task) {
        for (Task sub : task.getTasks()) {
            if (!sub.getActions(InvertSleepAction.class).isEmpty()) return true;
            if (hasSubtaskCard(sub)) return true;
        }
        return false;
    }

    // 从卡片沿「执行」输入向上回溯：挂在启用的开始卡下才算生效
    private static boolean linkedFromEnabledStart(Action action, Task task) {
        Set<String> visited = new HashSet<>();
        while (action != null && visited.add(action.getId())) {
            if (action instanceof StartAction start) return start.isEnable();
            if (action instanceof ExecuteAction execute) {
                Pin from = execute.getInPin().getLinkedPin(task);
                if (from == null) return false;
                action = task.getAction(from.getOwnerId());
                continue;
            }
            // 中间夹着条件/循环等非执行链动作，无法简单回溯，按已连接处理，避免误关
            return true;
        }
        return false;
    }

    // 参数变更后调用：关闭就停监听；开启且亮屏就按新参数重建判定
    public static void refresh() {
        InvertSleepController controller = instance;
        if (controller == null) return;
        // 卡片执行后也要校验归属：被关闭的任务里手动跑卡片不应让功能常驻
        validateOwner();
        if (!SettingSaver.INVERT_SLEEP_ENABLED.get()) {
            controller.stopSensors();
            return;
        }
        if (!isInteractive(controller.service)) return;
        // 亮屏快判不打断，等它自己超时转入持续监听时再读新参数
        if (controller.stage == STAGE_QUICK) return;
        controller.startMonitor();
    }

    public static void onScreenOn() {
        InvertSleepController controller = instance;
        if (controller != null) controller.handleScreenOn();
    }

    public static void onScreenOff() {
        InvertSleepController controller = instance;
        if (controller != null) controller.handleScreenOff();
    }

    // 亮屏：过滤场景与来电后，先判一次是否仍倒立；倒立就继续息屏（口袋中误亮屏同样处理）
    private void handleScreenOn() {
        if (!SettingSaver.INVERT_SLEEP_ENABLED.get()) return;
        if (!service.isEnabled()) return;
        if (!isInteractive(service)) return;
        if (isRinging()) return;
        scopeCheckedAt = -1;
        if (!inScope()) return;
        if (SystemClock.elapsedRealtime() < pausedUntil) return;
        startQuickCheck();
    }

    // 灭屏：停采样
    private void handleScreenOff() {
        stopSensors();
    }

    // 亮屏快判：GAME 档采样，连续两帧落在倒立带就息屏，超时转持续监听兜底
    private void startQuickCheck() {
        if (sensorManager == null) return;
        Sensor sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (sensor == null) {
            startMonitor();
            return;
        }
        stopSensors();
        detector = createDetector();
        stage = STAGE_QUICK;
        quickHits = 0;
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
        handler.postDelayed(quickTimeout, QUICK_WINDOW);
        AppLog.d(TAG, "开始亮屏快判");
    }

    // 持续监听：有重力传感器优先用它（平台已滤掉运动分量），否则用加速度 + 低通
    private void startMonitor() {
        if (sensorManager == null) return;
        stopSensors();
        detector = createDetector();
        hasFilter = false;
        stage = STAGE_MONITOR;
        Sensor gravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        useGravity = gravity != null;
        Sensor sensor = useGravity ? gravity : sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (sensor == null) {
            stage = STAGE_IDLE;
            return;
        }
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
    }

    private void stopSensors() {
        if (sensorManager != null) sensorManager.unregisterListener(this);
        handler.removeCallbacks(quickTimeout);
        stage = STAGE_IDLE;
    }

    private void release() {
        stopSensors();
        handler.removeCallbacksAndMessages(null);
    }

    private InvertDetector createDetector() {
        int angle = switch (SettingSaver.INVERT_SLEEP_ANGLE.get()) {
            case 0 -> 20;
            case 2 -> 45;
            default -> 30;
        };
        long dwell = BASE_DWELL + SettingSaver.INVERT_SLEEP_DWELL.get() * 1000L;
        return new InvertDetector(angle, dwell);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!SettingSaver.INVERT_SLEEP_ENABLED.get()) return;
        int type = event.sensor.getType();
        if (stage == STAGE_QUICK && type == Sensor.TYPE_ACCELEROMETER) {
            handleQuick(event);
            return;
        }
        if (stage != STAGE_MONITOR) return;
        if (type == Sensor.TYPE_GRAVITY) {
            handleMonitor(event.values[0], event.values[1], event.values[2], false);
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            handleMonitor(event.values[0], event.values[1], event.values[2], true);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void handleQuick(SensorEvent event) {
        if (SystemClock.elapsedRealtimeNanos() - event.timestamp > SAMPLE_STALE_NS) return;
        if (!detector.inBand(event.values[0], event.values[1], event.values[2])) {
            quickHits = 0;
            return;
        }
        if (++quickHits < QUICK_HITS) return;
        AppLog.d(TAG, "亮屏判定为倒立");
        fire("亮屏倒立");
    }

    private void handleMonitor(float x, float y, float z, boolean raw) {
        // 加速度兜底：一阶低通压掉走动/甩动的短时抖动
        if (raw) {
            if (!hasFilter) {
                filterX = x;
                filterY = y;
                filterZ = z;
                hasFilter = true;
            } else {
                filterX += (x - filterX) * 0.25f;
                filterY += (y - filterY) * 0.25f;
                filterZ += (z - filterZ) * 0.25f;
            }
            x = filterX;
            y = filterY;
            z = filterZ;
        }

        if (!inScope()) {
            detector.reset();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (detector.update(x, y, z, now)) fire("持续倒立");
    }

    private void fire(String reason) {
        long now = SystemClock.elapsedRealtime();
        if (now < pausedUntil) return;
        if (stage == STAGE_IDLE) return;
        stopSensors();
        performOff(reason);
    }

    private void performOff(String reason) {
        long now = SystemClock.elapsedRealtime();
        if (fused(now)) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            AppLog.d(TAG, "系统版本低于 9，无法执行锁屏");
            return;
        }
        fireTimes.add(now);
        stopSensors();
        AppLog.d(TAG, "息屏：" + reason);
        try {
            service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
        } catch (Throwable e) {
            AppLog.e(TAG, "息屏失败", e);
        }
    }

    // 熔断：10 秒内触发 3 次说明出现异常循环，暂停 30 秒
    private boolean fused(long now) {
        fireTimes.removeIf(time -> now - time > FUSE_WINDOW);
        if (fireTimes.size() < FUSE_THRESHOLD) return false;
        pausedUntil = now + FUSE_PAUSE;
        fireTimes.clear();
        AppLog.d(TAG, "触发过于频繁，暂停 30 秒");
        return true;
    }

    private boolean inScope() {
        long now = SystemClock.elapsedRealtime();
        if (now - scopeCheckedAt < SCOPE_CACHE) return scopeAllowed;
        scopeCheckedAt = now;
        scopeAllowed = computeScope();
        return scopeAllowed;
    }

    private boolean computeScope() {
        if (!SettingSaver.INVERT_SLEEP_SCOPE.get()) return true;
        KeyguardManager keyguard = (KeyguardManager) service.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard != null && keyguard.isKeyguardLocked()) return true;
        TaskInfoSummary summary = TaskInfoSummary.getInstance();
        TaskInfoSummary.PackageActivity activity = summary.getPackageActivity();
        return activity != null && summary.isLauncherApp(activity.packageName());
    }

    // 来电响铃时不判定，避免倒着拿接不到电话
    private boolean isRinging() {
        AudioManager audio = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
        return audio != null && audio.getMode() == AudioManager.MODE_RINGTONE;
    }

    private static boolean isInteractive(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null && power.isInteractive();
    }
}
