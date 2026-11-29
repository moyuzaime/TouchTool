package top.bogey.touch_tool.service.super_user.shell;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.utils.AppLog;

public class CommandShellSession extends ShellSession {
    private final static String EXIT_MARKER = "EXIT_MARKER";
    // 单条命令输出上限：日志/进程列表这类命令可能瞬间刷出几十 MB，不能无限堆进 StringBuilder
    private final static int MAX_OUTPUT_CHARS = 1024 * 1024;

    public CommandShellSession(String cmd) throws Exception {
        super(cmd);
    }

    public synchronized CmdResult runCommand(String cmd) {
        try {
            writeLine(cmd);
            writeLine("echo");
            writeLine("echo " + EXIT_MARKER + ":$?");

            StringBuilder output = new StringBuilder();
            boolean truncated = false;
            String line;
            while ((line = outputReader.readLine()) != null) {
                if (line.startsWith(EXIT_MARKER)) {
                    int exitCode = Integer.parseInt(line.substring(EXIT_MARKER.length() + 1));
                    return new CmdResult(exitCode == 0, truncated ? output + "\n[输出已截断]" : output.toString().trim());
                }
                if (output.length() < MAX_OUTPUT_CHARS) {
                    int remain = MAX_OUTPUT_CHARS - output.length();
                    if (line.length() <= remain) {
                        output.append(line);
                    } else {
                        output.append(line, 0, remain);
                        truncated = true;
                    }
                    if (output.length() < MAX_OUTPUT_CHARS) output.append('\n');
                } else {
                    truncated = true;
                }
            }

            return new CmdResult(false, "");

        } catch (Exception e) {
            AppLog.e(e);
            return new CmdResult(false, e.getMessage());
        }
    }
}
