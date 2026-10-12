package com.zllcy.process;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 执行外部命令，把子进程输出实时转给调用方给的 {@link CommandListener}。
 * 输出落到哪由调用方决定，这一层不认识控制台和日志区。
 *
 * @author zllcy
 */
public final class CmdExecutorUtil {

    /** 失败原因总在输出尾部，而 yt-dlp 的输出可能有几十万行 */
    private static final int TAIL_LIMIT = 20;

    private CmdExecutorUtil() {
    }

    /** 输出打到控制台。启动失败返回 notLaunched，不抛异常 */
    public static CommandResult execute(List<String> command, Charset charset) {
        return execute(command, charset, CommandListener.CONSOLE);
    }

    /**
     * 启动失败返回 notLaunched，不抛异常。
     *
     * @param command  命令与参数，第一个元素是可执行文件路径
     * @param charset  子进程输出的解码字符集；yt-dlp 和 tdl 编码不同，不能用平台默认
     * @param listener 输出与生命周期回调
     */
    public static CommandResult execute(List<String> command, Charset charset, CommandListener listener) {
        Path executable = Paths.get(command.get(0));
        if (looksLikePath(executable) && !Files.isRegularFile(executable)) {
            return CommandResult.notLaunched(
                    "找不到可执行文件: " + executable + "（请在 config.properties 中修正对应路径）");
        }

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            return CommandResult.notLaunched(describeLaunchFailure(e, executable));
        }

        // 必须在读输出前回调：用户可能在读到第一行前就点了取消
        listener.onStarted(process);

        Deque<String> tail = new ArrayDeque<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), charset))) {
            String line;
            while ((line = reader.readLine()) != null) {
                listener.onOutput(line);
                if (tail.size() == TAIL_LIMIT) {
                    tail.removeFirst();
                }
                tail.addLast(line);
            }
        } catch (IOException e) {
            // 子进程异常退出会关掉管道；退出码才是权威判据
        }

        try {
            return CommandResult.launched(process.waitFor(), new ArrayList<>(tail));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            killTree(process);
            return CommandResult.notLaunched("已中断");
        }
    }

    /**
     * 强杀进程及其全部后代，取消下载用。
     * <p>
     * <b>顺序不能反</b>：父进程一死，Windows 会把子进程改挂到别的父节点上，{@code descendants()} 再也找不到。
     * 也不能只杀父进程：后代继承着 stdout 管道的写端，只要有一个活着 {@code readLine()} 就读不到 EOF，
     * 实测多阻塞 5.5 秒（换成 ffmpeg 合并是好几分钟）。
     */
    public static void killTree(Process process) {
        // 进程已退出则不动手：Windows 会回收 PID，可能已经分给别的进程
        if (process == null || !process.isAlive()) {
            return;
        }
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    /** 只对像路径的值做存在性预检；裸命令名（如 tdl）留给 ProcessBuilder 到 PATH 里找 */
    private static boolean looksLikePath(Path path) {
        return path.isAbsolute() || path.getNameCount() > 1;
    }

    /** 把 CreateProcess 的原始报错换成人话 */
    private static String describeLaunchFailure(IOException e, Path executable) {
        String message = String.valueOf(e.getMessage());
        if (message.contains("error=2")) {
            return "找不到可执行文件: " + executable + "（不在 PATH 中，或路径写错）";
        }
        if (message.contains("error=5")) {
            return "无法执行 " + executable + "（权限不足，或被安全软件拦截）";
        }
        if (message.contains("error=193")) {
            return executable + " 不是有效的可执行文件（可能下错了架构）";
        }
        if (message.contains("error=740")) {
            return executable + " 需要管理员权限运行";
        }
        return "启动失败: " + message;
    }
}
