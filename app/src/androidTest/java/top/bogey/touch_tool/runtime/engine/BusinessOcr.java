package top.bogey.touch_tool.runtime.engine;

import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.graphics.Bitmap;

import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import top.bogey.touch_tool.perf.Bench;

/** 只向隔离测试进程临时挂载测试包的离线拉丁文字模型，不覆盖宿主资源或用户模型。 */
final class BusinessOcr implements AutoCloseable {
    private final Resources resources = Bench.app.getApplicationContext().getResources();
    private final ResourcesLoader loader = new ResourcesLoader();
    private final Path folder;
    private ResourcesProvider provider;
    private TextRecognizer reader;

    // 识别器使用宿主 AssetManager。只复制测试 APK 中固定目录内的模型，不加载其它资源。
    BusinessOcr() throws IOException {
        if (!"top.bogey.touch_tool.r0".equals(Bench.app.getPackageName()))
            throw new IllegalStateException("仅允许隔离包读取测试模型");
        folder = Files.createTempDirectory(Bench.app.getCacheDir().toPath(), "test-ocr-");
        try {
            var inst = InstrumentationRegistry.getInstrumentation();
            try (ZipFile apk = new ZipFile(inst.getContext().getApplicationInfo().sourceDir)) {
                var entries = apk.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (!entry.getName().startsWith("assets/mlkit-google-ocr-models/") || entry.isDirectory()) continue;
                    Path file = folder.resolve(entry.getName()).normalize();
                    if (!file.startsWith(folder)) throw new IOException("测试模型目录异常");
                    Files.createDirectories(file.getParent());
                    try (var input = apk.getInputStream(entry)) {
                        Files.copy(input, file);
                    }
                }
            }
            provider = ResourcesProvider.loadFromDirectory(folder.toString(), null);
            loader.addProvider(provider);
            inst.runOnMainSync(() -> resources.addLoaders(loader));
            reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        } catch (IOException | RuntimeException | Error failure) {
            try { close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    // 在工作线程等待真实识别完成，超时或模型不可用时停止采集。
    String read(Bitmap input) throws Exception {
        return Tasks.await(reader.process(InputImage.fromBitmap(input, 0)), 15, TimeUnit.SECONDS).getText();
    }

    // 从宿主卸载后仅删除本轮私有临时目录。
    @Override public void close() throws IOException {
        try {
            if (reader != null) reader.close();
        } finally {
            try {
                if (provider != null) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> resources.removeLoaders(loader));
                    loader.removeProvider(provider);
                    provider.close();
                }
            } finally {
                try (var paths = Files.walk(folder)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(path);
                }
            }
        }
    }
}
