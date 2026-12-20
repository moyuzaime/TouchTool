package top.bogey.touch_tool.perf;

import android.os.Process;
import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.runner.Description;
import org.junit.runner.Result;
import org.junit.runner.notification.RunListener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 仅由 R23 单项隔离测试注册。先同步设备副本，再经原有 instrumentation 状态通道回传。 */
public final class EnduranceJournal extends RunListener {
    private static final int RUN_LIMIT = 16 * 1024 * 1024;
    private static final int TOTAL_LIMIT = 128 * 1024 * 1024;
    private static File journal;
    private static String id;
    private static int index;
    private static long bytes;

    // 每批留足独立配额，历史记录由调度方归档，不在这里轮转或覆盖。
    @Override public void testRunStarted(Description description) throws Exception {
        String run = Bench.args.getString("r23Run", "");
        if (!Bench.app.getPackageName().equals("top.bogey.touch_tool.r0") || !run.matches("[a-f0-9]{32}")) {
            throw new IOException("仅允许隔离包及有效运行编号");
        }
        File base = Bench.app.getExternalFilesDir(null);
        if (base == null) throw new IOException("设备存储不可用");
        File dir = new File(base, "r23");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建采集目录");
        File[] files = dir.listFiles();
        if (files == null || files.length >= 256) throw new IOException("请核对并归档历史采集");
        long reserved = RUN_LIMIT;
        for (File file : files) reserved += file.length();
        if (reserved > TOTAL_LIMIT || dir.getUsableSpace() < RUN_LIMIT) {
            throw new IOException("设备采集空间不足");
        }
        synchronized (EnduranceJournal.class) {
            File path = new File(dir, run + ".jsonl");
            if (journal != null || !path.createNewFile()) throw new IOException("重复采集");
            index = 0;
            bytes = 0;
            id = run;
            journal = path;
        }
    }

    // 单调时钟、进程与连续编号供主机复核。设备端写入失败直接使该轮无效。
    static synchronized void record(JSONObject row) throws Exception {
        if (journal == null || index >= 640 || journal.length() != bytes) throw new IOException("采集记录异常");
        row.put("r23Run", id).put("r23Index", index).put("r23Pid", Process.myPid())
                .put("r23Time", SystemClock.elapsedRealtime());
        byte[] data = (row + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes + data.length > RUN_LIMIT) throw new IOException("采集记录超出上限");
        try (FileOutputStream out = new FileOutputStream(journal, true)) {
            out.write(data);
            out.getFD().sync();
        }
        bytes += data.length;
        index++;
    }

    // 尾标只在单个测试正常通过且已发出样本后落盘，失败与跳过不签发尾标。
    @Override public void testRunFinished(Result result) throws Exception {
        synchronized (EnduranceJournal.class) {
            if (result.wasSuccessful() && result.getRunCount() == 1 && result.getIgnoreCount() == 0 && index >= 2) {
                record(new JSONObject().put("kind", "r23End").put("suite", Bench.args.getString("suite"))
                        .put("phase", Bench.args.getString("phase", Bench.args.getString("suite"))));
            }
            journal = null;
        }
    }
}
