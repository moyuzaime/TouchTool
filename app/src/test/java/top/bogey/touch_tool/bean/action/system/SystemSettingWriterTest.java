package top.bogey.touch_tool.bean.action.system;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import top.bogey.touch_tool.bean.action.system.SystemSettingWriter.SettingDef;
import top.bogey.touch_tool.bean.action.system.SystemSettingWriter.SettingType;
import top.bogey.touch_tool.bean.action.system.SystemSettingWriter.Status;
import top.bogey.touch_tool.service.super_user.CmdResult;

import static org.junit.Assert.*;

/** 只记录调用和参数。既不接 Android 设置提供器，也不运行命令。 */
public class SystemSettingWriterTest {
    private static final SettingDef INT = new SettingDef("test", "system", SettingType.INT);
    private static final SettingDef FLOAT = new SettingDef("test", "global", SettingType.FLOAT);
    private static final SettingDef TEXT = new SettingDef("test", "secure", SettingType.STRING);

    private static final class Fake implements SystemSettingWriter.Backend {
        final List<String> calls = new ArrayList<>();
        boolean allowed = true;
        boolean accepted = true;
        boolean available = true;
        RuntimeException putError;
        RuntimeException commandError;
        CmdResult reply = new CmdResult(true, "");
        String stopAt;
        Object typed;
        String line;

        // 在指定的调用之后收到停止信号。
        Status submit(int channel, SettingDef def, String value) {
            return SystemSettingWriter.submit(channel, def, value, () -> calls.contains(stopAt), this).status();
        }

        @Override public boolean canWrite(String namespace) {
            calls.add("check/" + namespace);
            return allowed;
        }

        @Override public boolean put(SettingDef def, Object value) {
            calls.add("put/" + def.namespace());
            typed = value;
            if (putError != null) throw putError;
            return accepted;
        }

        @Override public Function<String, CmdResult> shell() {
            calls.add("shell");
            if (!available) return null;
            return command -> {
                calls.add("command");
                line = command;
                if (commandError != null) throw commandError;
                return reply;
            };
        }
    }

    // 显式 Shell 即使也有 API 权限，仍只提交一个完整参数。
    @Test public void shellSkipsApiAndQuotesOneArgument() {
        Fake fake = new Fake();
        assertEquals(Status.SUCCESS, fake.submit(2, TEXT, " 甲's $HOME & ;\n\"\\  "));
        assertEquals(List.of("shell", "command"), fake.calls);
        assertEquals("settings put secure test ' 甲'\\''s $HOME & ;\n\"\\  '", fake.line);
    }

    // API 只转换数字，原样保留文本。未识别的通道与 0 一样优先走 API。
    @Test public void typedValuesAndLegacyChannel() {
        for (int channel : List.of(0, 1, -1, 3)) {
            Fake fake = new Fake();
            assertEquals(Status.SUCCESS, fake.submit(channel, INT, " 0012 "));
            assertEquals(12, fake.typed);
            assertEquals(Status.SUCCESS, fake.submit(channel, FLOAT, " 1.25 "));
            assertEquals(1.25f, fake.typed);
            assertEquals(Status.SUCCESS, fake.submit(channel, TEXT, "  原文 "));
            assertEquals("  原文 ", fake.typed);
            assertEquals(List.of("check/system", "put/system", "check/global", "put/global",
                    "check/secure", "put/secure"), fake.calls);
        }
    }

    // 显式 API 无权限、格式错误或写入返回 false 都不得误报或改走命令。
    @Test public void explicitApiNeverFallsThrough() {
        Fake fake = new Fake();
        fake.allowed = false;
        assertEquals(Status.DENIED, fake.submit(1, TEXT, "input"));
        fake.allowed = true;
        assertEquals(Status.INVALID, fake.submit(1, INT, "bad"));
        fake.accepted = false;
        assertEquals(Status.REJECTED, fake.submit(1, FLOAT, "2"));
        assertEquals(List.of("check/secure", "check/system", "check/global", "put/global"), fake.calls);
    }

    // 自动模式只在明确未写入时切换一次通道，命令沿用原始字符串。
    @Test public void automaticFallbackOnlyAfterKnownFailure() {
        Fake fake = new Fake();
        fake.allowed = false;
        assertEquals(Status.SUCCESS, fake.submit(0, TEXT, "x"));
        fake.allowed = true;
        assertEquals(Status.SUCCESS, fake.submit(0, INT, "bad"));
        fake.accepted = false;
        assertEquals(Status.SUCCESS, fake.submit(0, FLOAT, " 1.20 "));
        assertEquals("settings put global test ' 1.20 '", fake.line);
        assertEquals(List.of("check/secure", "shell", "command", "check/system", "shell", "command",
                "check/global", "put/global", "shell", "command"), fake.calls);
    }

    // 后端已经收到写入时，任何异常都不能被误认为本地解析错误。
    @Test public void apiExceptionSuppressesSecondSubmission() {
        for (RuntimeException error : List.of(new NumberFormatException(), new SecurityException(), new IllegalStateException())) {
            Fake fake = new Fake();
            fake.putError = error;
            assertEquals(Status.UNKNOWN, fake.submit(0, INT, "42"));
            assertEquals(List.of("check/system", "put/system"), fake.calls);
        }
    }

    // 特权服务缺失、命令失败、返回为空和抛异常均不可重放。
    @Test public void shellFailureAndIndeterminateReply() {
        Fake fake = new Fake();
        fake.available = false;
        assertEquals(Status.UNAVAILABLE, fake.submit(2, TEXT, "x"));
        fake.available = true;
        fake.reply = new CmdResult(false, "rejected");
        assertEquals(new SystemSettingWriter.Result(Status.FAILED, "rejected"),
                SystemSettingWriter.submit(2, TEXT, "x", () -> false, fake));
        fake.reply = null;
        assertEquals(Status.UNKNOWN, fake.submit(2, TEXT, "x"));
        fake.commandError = new IllegalStateException();
        assertEquals(Status.UNKNOWN, fake.submit(2, TEXT, "x"));
        assertEquals(List.of("shell", "shell", "command", "shell", "command", "shell", "command"), fake.calls);
    }

    // 不能表达的参数在后端调用之前拒绝。
    @Test public void absentOrTruncatedValuesAreNotSubmitted() {
        Fake fake = new Fake();
        assertEquals(Status.INVALID, fake.submit(0, TEXT, null));
        assertEquals(Status.INVALID, fake.submit(1, TEXT, ""));
        assertEquals(Status.INVALID, fake.submit(2, TEXT, "a\0b"));
        assertTrue(fake.calls.isEmpty());
    }

    // 起步前、权限检查后、切换通道前和命令服务选择后分别停止。
    @Test public void stopBeforeEachDispatch() {
        Fake fake = new Fake();
        assertEquals(Status.STOPPED, SystemSettingWriter.submit(0, INT, "1", () -> true, fake).status());
        assertTrue(fake.calls.isEmpty());
        fake.accepted = false;
        fake.stopAt = "check/system";
        assertEquals(Status.STOPPED, fake.submit(0, INT, "1"));
        fake.stopAt = "put/global";
        assertEquals(Status.STOPPED, fake.submit(0, FLOAT, "1"));
        fake.stopAt = "shell";
        assertEquals(Status.STOPPED, fake.submit(2, TEXT, "x"));
        assertEquals(List.of("check/system", "check/global", "put/global", "shell"), fake.calls);
    }
}
