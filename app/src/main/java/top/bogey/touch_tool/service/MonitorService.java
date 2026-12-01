package top.bogey.touch_tool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.KeyEvent;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.sensor.FlipDetector;

/**
 * 传感器/媒体/电源类事件前台服务：托管传感器监听、媒体键回调、音量键长按（Android 15+）与安装卸载广播，
 * 事件统一走 TaskInfoSummary.setXxxInfo → tryStartActions 既有模式；与无障碍解耦。
 */
public class MonitorService extends Service {
    private final static int NOTIFICATION_ID = 10004;

    // 传感器事件类型码，与 SensorStartAction 的类型下拉一致
    public final static int SENSOR_SHAKE = 0;
    public final static int SENSOR_FLIP = 1;
    public final static int SENSOR_PROXIMITY = 2;
    public final static int SENSOR_LIGHT = 3;

    // 事件触发默认阈值与冷却
    private final static float SHAKE_THRESHOLD = 20f;   // 加速度模长 m/s²
    private final static float LIGHT_THRESHOLD = 100f;  // 勒克斯
    private final static long SHAKE_COOLDOWN = 1000;
    private final static long FLIP_COOLDOWN = 1500;
    private final static long PROXIMITY_COOLDOWN = 1000;
    private final static long LIGHT_COOLDOWN = 2000;

    // 键控注册表：只要存在任一启用的监控类开始动作就保活
    private final static Set<String> activeKeys = ConcurrentHashMap.newKeySet();

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SensorManager sensorManager;
    private SensorEventListener sensorListener;
    private MediaSession mediaSession;
    private BroadcastReceiver packageReceiver;

    // 音量键长按由无障碍服务 onKeyEvent 兜底上报（SDK 无公开长按监听接口），本服务不监听按键

    private long lastShakeTime;
    private long lastProximityTime;
    private long lastLightTime;

    // 翻转方向由朝向状态机判定：朝上/朝下/过渡带 + 稳定窗口 + 冷却，结果以方向掩码随事件带出
    private final FlipDetector flipDetector = new FlipDetector(FLIP_COOLDOWN);
    // 翻转优先用平台融合的重力向量，原始加速度含运动分量（走动/甩动）会被误判成朝向
    private boolean useGravitySensor;
    private float filteredZ = Float.NaN;
    // onStartCommand 每次 refresh 都会进来，事件源只注册一次
    private boolean monitorStarted;

    public static void ensureKey(String key) {
        activeKeys.add(key);
        refresh(MainApplication.getInstance());
    }

    public static void releaseKey(String key) {
        activeKeys.remove(key);
        refresh(MainApplication.getInstance());
    }

    public static void clearAllKeys() {
        activeKeys.clear();
    }

    public static void refresh(Context context) {
        Intent intent = new Intent(context, MonitorService.class);
        if (activeKeys.isEmpty()) {
            context.stopService(intent);
        } else {
            try {
                context.startService(intent);
            } catch (RuntimeException e) {
                AppLog.e("监控服务", "启动服务失败", e);
            }
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        createNotification();
        startMonitor();
        return START_STICKY;
    }

    // 注册全部事件源：传感器/媒体键/安装卸载广播（音量键由无障碍服务兜底）
    private void startMonitor() {
        if (monitorStarted) return;
        monitorStarted = true;
        startSensors();
        startMediaSession();
        startPackageReceiver();
    }

    private void startSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) return;

        sensorListener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                switch (event.sensor.getType()) {
                    case Sensor.TYPE_ACCELEROMETER -> handleAccelerometer(event);
                    case Sensor.TYPE_GRAVITY -> handleFlip(event.values[2], System.currentTimeMillis());
                    case Sensor.TYPE_PROXIMITY -> handleProximity(event);
                    case Sensor.TYPE_LIGHT -> handleLight(event);
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {
            }
        };

        Sensor accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer != null) sensorManager.registerListener(sensorListener, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        Sensor gravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        useGravitySensor = gravity != null;
        if (useGravitySensor) sensorManager.registerListener(sensorListener, gravity, SensorManager.SENSOR_DELAY_GAME);
        Sensor proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        if (proximity != null) sensorManager.registerListener(sensorListener, proximity, SensorManager.SENSOR_DELAY_NORMAL);
        Sensor light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null) sensorManager.registerListener(sensorListener, light, SensorManager.SENSOR_DELAY_NORMAL);
    }

    // 摇一摇：加速度模长超过阈值；翻转走 handleFlip（优先取重力传感器）
    private void handleAccelerometer(SensorEvent event) {
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        long now = System.currentTimeMillis();

        float magnitude = (float) Math.sqrt(x * x + y * y + z * z);
        if (magnitude >= SHAKE_THRESHOLD && now - lastShakeTime >= SHAKE_COOLDOWN) {
            lastShakeTime = now;
            postSensor(SENSOR_SHAKE, magnitude);
        }

        // 没有重力传感器时才用加速度兜底：一阶低通滤掉运动分量
        if (!useGravitySensor) handleFlip(filterZ(z), now);
    }

    // 翻转：喂一次重力 z 轴采样，命中方向时上报（值即触发时的 z 轴分量）
    private void handleFlip(float z, long now) {
        int flipMask = flipDetector.update(z, now);
        if (flipMask != 0) postSensor(SENSOR_FLIP, z, flipMask);
    }

    // 加速度兜底滤波：时间常数约 80 毫秒，保留重力、压掉走动/甩动的短时抖动
    private float filterZ(float z) {
        if (Float.isNaN(filteredZ)) filteredZ = z;
        else filteredZ += (z - filteredZ) * 0.25f;
        return filteredZ;
    }

    private void handleProximity(SensorEvent event) {
        float value = event.values[0];
        long now = System.currentTimeMillis();
        // 靠近时为近（值接近 0），远离时为远（值接近最大量程）；只在靠近时触发
        boolean near = value < 5f || value < event.sensor.getMaximumRange() / 2f;
        if (near && now - lastProximityTime >= PROXIMITY_COOLDOWN) {
            lastProximityTime = now;
            postSensor(SENSOR_PROXIMITY, 1f);
        }
    }

    private void handleLight(SensorEvent event) {
        float lux = event.values[0];
        long now = System.currentTimeMillis();
        if (lux >= LIGHT_THRESHOLD && now - lastLightTime >= LIGHT_COOLDOWN) {
            lastLightTime = now;
            postSensor(SENSOR_LIGHT, lux);
        }
    }

    private void postSensor(int type, float value) {
        postSensor(type, value, 0);
    }

    // direction 仅翻转使用：FlipDetector 的方向掩码，其它类型传 0
    private void postSensor(int type, float value, int direction) {
        handler.post(() -> TaskInfoSummary.getInstance().setSensorInfo(type, value, direction));
    }

    private void startMediaSession() {
        MediaSessionManager manager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (manager == null) return;
        mediaSession = new MediaSession(this, "TouchToolMonitor");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                KeyEvent event = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    handler.post(() -> TaskInfoSummary.getInstance().setMediaButtonInfo(event.getKeyCode()));
                    return true;
                }
                return super.onMediaButtonEvent(mediaButtonIntent);
            }
        });
        mediaSession.setActive(true);
    }

    // 音量键长按由 MainAccessibilityService.onKeyEvent 兜底（长按 2 秒上报 setVolumeKeyInfo）
    @SuppressWarnings("deprecation")
    private void startPackageReceiver() {
        packageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                Uri data = intent.getData();
                String packageName = data == null ? "" : data.getSchemeSpecificPart();
                handler.post(() -> TaskInfoSummary.getInstance().setAppInstallInfo(action, packageName));
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addDataScheme("package");
        ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        monitorStarted = false;
        if (sensorManager != null && sensorListener != null) {
            sensorManager.unregisterListener(sensorListener);
        }
        sensorListener = null;

        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }

        if (packageReceiver != null) {
            try {
                unregisterReceiver(packageReceiver);
            } catch (Exception ignored) {
            }
            packageReceiver = null;
        }

        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(NOTIFICATION_ID);
    }

    private void createNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

            NotificationChannel runningChannel = notificationManager.getNotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL);
            if (runningChannel == null) {
                runningChannel = new NotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL, getString(R.string.app_setting_forge_service_channel_title), NotificationManager.IMPORTANCE_DEFAULT);
                runningChannel.setDescription(getString(R.string.app_setting_forge_service_channel_desc));
                notificationManager.createNotificationChannel(runningChannel);
            }

            Notification foregroundNotification = new NotificationCompat.Builder(this, CaptureService.FOREGROUND_NOTIFICATION_CHANNEL).build();
            startForeground(NOTIFICATION_ID, foregroundNotification);
        }
    }
}
