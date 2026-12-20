package top.bogey.touch_tool.utils;

import android.graphics.Bitmap;

import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;

import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.ScreenFrame;

import static org.junit.Assert.*;

/** 使用 ML Kit 同款 Task 控制完成时点，超时和任务中断都不主动取消识别。 */
public final class BarcodeLeaseDeviceTest {
    @Before public void setup() { Bench.require("r20"); }

    // 主缓存先释放，传给识别器的租约是唯一存活引用。
    private static ScreenFrame source() {
        var cache = new ScreenFrame.Cache(ScreenFrame.Channel.ACCESSIBILITY);
        ScreenFrame lease = cache.publish(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888));
        cache.clear();
        return lease;
    }

    @Test public void timeoutKeepsPixelsThroughLateSuccessOrFailure() {
        for (boolean fail : new boolean[]{false, true}) {
            ScreenFrame frame = source();
            Bitmap image = frame.bitmap();
            var work = new TaskCompletionSource<String>();
            try (frame) {
                assertThrows(TimeoutException.class, () -> BarcodeUtil.awaitFrame(frame, input -> {
                    assertSame(image, input);
                    return work.getTask();
                }, 1, TimeUnit.MILLISECONDS));
            }
            assertFalse(image.isRecycled());
            if (fail) work.setException(new IllegalArgumentException("迟到异常"));
            else work.setResult("迟到成功");
            assertTrue(image.isRecycled());
        }
    }

    @Test public void interruptionKeepsPixelsUntilWorkerActuallyReturns() throws Exception {
        ScreenFrame frame = source();
        Bitmap image = frame.bitmap();
        var work = new TaskCompletionSource<String>();
        CountDownLatch entered = new CountDownLatch(1);
        FutureTask<Void> waiting = new FutureTask<>(() -> {
            try (frame) {
                assertThrows(InterruptedException.class, () -> BarcodeUtil.awaitFrame(frame, input -> {
                    entered.countDown();
                    return work.getTask();
                }, 10, TimeUnit.SECONDS));
            }
            return null;
        });
        Thread thread = new Thread(waiting, "R20-barcode-await");
        thread.start();
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            thread.interrupt();
            waiting.get(3, TimeUnit.SECONDS);
            assertFalse(image.isRecycled());
        } finally {
            work.setResult("终态");
        }
        assertTrue(image.isRecycled());
    }

    @Test public void synchronousSuccessErrorAndRejectedSubmissionDoNotLeakReaders() throws Exception {
        ScreenFrame frame = source();
        Bitmap image = frame.bitmap();
        try (frame) {
            assertEquals("完成", BarcodeUtil.awaitFrame(frame, input -> Tasks.forResult("完成"), 1, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> BarcodeUtil.awaitFrame(frame,
                    input -> Tasks.forException(new IllegalStateException("识别失败")), 1, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> BarcodeUtil.awaitFrame(frame, input -> {
                throw new IllegalStateException("提交失败");
            }, 1, TimeUnit.SECONDS));
            assertFalse(image.isRecycled());
        }
        assertTrue(image.isRecycled());
        Bitmap external = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        try (ScreenFrame pin = ScreenFrame.borrowed(external)) {
            assertEquals("针脚", BarcodeUtil.awaitFrame(pin, input -> Tasks.forResult("针脚"), 1, TimeUnit.SECONDS));
        }
        assertFalse(external.isRecycled());
        external.recycle();
    }
}
