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
 * 执行外部命令，把子进程输出实时转发到控制台。
 *
 * @author zllcy
 * @date 2024-05-29 19:29
 */
public final class CmdExecutorUtil {

    /** 只保留最后这么多行输出——失败原因总在尾部，而 yt-dlp 输出可能有几十万行 */
    private static final int TAIL_LIMIT = 20;

    private CmdExecutorUtil() {
    }

    /**
     * 执行命令，输出打到控制台。进程起不来时返回 notLaunched 结果，而不是抛异常。
     */
    public static CommandResult execute(List<String> command, Charset charset) {
        return execute(command, charset, CommandListener.CONSOLE);
    }

    /**
     * 执行命令。进程起不来时返回 notLaunched 结果，而不是抛异常。
     *
     * @param command  命令与参数，第一个元素是可执行文件路径
     * @param charset  子进程输出的解码字符集。yt-dlp 和 tdl 输出编码不同，
     *                 不能图省事用平台默认字符集，见 config.properties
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

        // 必须在读输出之前回调：用户可能在读到第一行之前就点了取消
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
            // 子进程异常退出会关掉管道，读不到就算了，退出码才是权威判据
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
     * 强杀进程及其全部后代。取消下载用。
     * <p>
     * <b>顺序不能反</b>：父进程一死，它的子进程会被 Windows 改挂到别的父节点上，
     * {@code descendants()} 就再也找不到了，所以必须先杀后代。
     * <p>
     * <b>也不能只杀父进程</b>：后代继承了子进程 stdout 管道的写端，只要还有一个后代活着，
     * 上面那个 {@code readLine()} 就读不到 EOF。实测父进程被 destroyForcibly 之后，
     * 读循环又继续阻塞了 5.5 秒直到孙进程自己退出——换成 ffmpeg 合并大文件就是好几分钟，
     * 表现为任务永远停在「下载中」，后面排队的全不动。
     */
    public static void killTree(Process process) {
        // 进程已经退出时不能再动手：Windows 会回收 PID，可能已经分配给别人了
        if (process == null || !process.isAlive()) {
            return;
        }
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    /**
     * 只对「看起来像路径」的值做存在性预检。
     * 裸命令名（比如 tdl）留给 ProcessBuilder 去 PATH 里找，不能误判成文件不存在。
     */
    private static boolean looksLikePath(Path path) {
        return path.isAbsolute() || path.getNameCount() > 1;
    }

    /**
     * 把 "CreateProcess error=2, 系统找不到指定的文件。" 这类信息换成人话。
     */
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
