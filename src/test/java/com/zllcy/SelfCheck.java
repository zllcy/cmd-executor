package com.zllcy;

import com.zllcy.download.AbstractDownloader;
import com.zllcy.download.Downloader;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CmdExecutorUtil;
import com.zllcy.process.ProgressParser;
import com.zllcy.task.DownloadQueue;
import com.zllcy.task.DownloadTask;
import com.zllcy.task.TaskState;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 自检。不引测试框架（项目一贯的零依赖），直接 {@code java com.zllcy.SelfCheck} 跑。
 * <p>
 * 重点盖三样容易悄悄坏掉的东西：进度解析正则、杀进程树的真实效果、队列的取消语义。
 * 全程用本地假下载器，不碰网络，不写任何文件。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class SelfCheck {

    private static int passed;
    private static int failed;

    private SelfCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkProgressParser();
        checkConsolePathUnchanged();
        checkKillTree();
        checkCancelQueuedTask();
        checkCancelRunningTask();
        checkFailureReported();
        checkProgressReachesTask();

        System.out.println();
        System.out.println("通过 " + passed + " 项，失败 " + failed + " 项");
        if (failed > 0) {
            System.exit(1);
        }
    }

    // —— 各项检查 ——

    private static void checkProgressParser() {
        System.out.println("[进度解析]");
        // 这几行是从真实下载里抄下来的，不是编的
        near("45.3%", ProgressParser.YTDLP.parse(
                "[download]  45.3% of    5.16MiB at  746.36KiB/s ETA 00:07"), 0.453);
        near("100%", ProgressParser.YTDLP.parse(
                "[download] 100% of    5.16MiB in 00:00:03 at 1.56MiB/s"), 1.0);
        near("0.1%", ProgressParser.YTDLP.parse(
                "[download]   0.1% of    5.16MiB at  746.36KiB/s ETA 00:07"), 0.001);

        // 这几条必须用 near 而不是 is：parse 返回 double，装箱成 Double，
        // 而 Double(-1.0).equals(Integer(-1)) 恒为 false，用 is 会假失败
        near("Destination 行不算进度", ProgressParser.YTDLP.parse(
                "[download] Destination: clip.f137.mp4"), -1);
        near("无关行不算进度", ProgressParser.YTDLP.parse("[Merger] Merging formats"), -1);
        near("畸形输入不抛异常", ProgressParser.YTDLP.parse("[download] 1.2.3% of x"), -1);
        near("tdl 不解析进度", ProgressParser.NONE.parse("[download] 50%"), -1);
    }

    /** 两参数的 execute 是命令行模式的入口，输出必须仍然原样打到 System.out */
    private static void checkConsolePathUnchanged() throws Exception {
        System.out.println("[命令行输出路径]");
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean succeeded;
        try {
            System.setOut(new PrintStream(buffer, true, "UTF-8"));
            succeeded = CmdExecutorUtil.execute(
                    Arrays.asList("cmd", "/c", "echo hello-from-console"),
                    StandardCharsets.UTF_8).ok();
        } finally {
            System.setOut(original);
        }
        // 断言必须放在恢复 System.out 之后，否则 PASS 那行会跟着被打进缓冲区里看不见
        ok("命令执行成功", succeeded);
        ok("输出仍然打到控制台", buffer.toString("UTF-8").contains("hello-from-console"));
    }

    /**
     * 杀进程树。这条是本项目最容易想当然的地方——只杀父进程的话，
     * 孙进程会一直占着输出管道的写端，我们这边 readLine() 读不到 EOF，任务永远不结束。
     * 所以这里必须带一个对照组，证明「不做」确实会坏。
     */
    private static void checkKillTree() throws Exception {
        System.out.println("[杀进程树]");

        // 对照组：只 destroyForcibly 父进程
        Process control = spawnWithGrandchild("8");
        BufferedReader controlReader = reader(control);
        Thread.sleep(1000);
        control.destroyForcibly();
        // 必须在 drain 之前查：drain 之所以能返回，正是因为孙进程已经死了，那之后查必然是 false
        ok("对照：孙进程在父进程被杀后仍然活着", control.toHandle().descendants()
                .anyMatch(ProcessHandle::isAlive));
        long elapsed = drain(controlReader);
        ok("对照：只杀父进程时读循环被孙进程挂住（实测 " + elapsed + "ms）", elapsed > 2000);

        // 实验组：killTree
        Process killed = spawnWithGrandchild("8");
        BufferedReader killedReader = reader(killed);
        Thread.sleep(1000);
        CmdExecutorUtil.killTree(killed);
        elapsed = drain(killedReader);
        ok("killTree 后读循环立刻结束（实测 " + elapsed + "ms）", elapsed < 1000);
        ok("killTree 后没有后代存活", killed.toHandle().descendants()
                .noneMatch(ProcessHandle::isAlive));
    }

    private static void checkCancelQueuedTask() throws Exception {
        System.out.println("[取消排队中的任务]");
        DownloadQueue queue = newQueue("cmd", "/c", "exit", "0");
        DownloadTask first = queue.add("https://example.com/1");
        DownloadTask second = queue.add("https://example.com/2");
        DownloadTask third = queue.add("https://example.com/3");

        ok("取消排队中的任务被接受", queue.cancel(second));
        queue.start();
        awaitIdle(queue);

        is("第 1 个正常完成", first.state(), TaskState.SUCCEEDED);
        is("第 2 个被取消且没被执行", second.state(), TaskState.CANCELED);
        is("第 3 个不受影响", third.state(), TaskState.SUCCEEDED);
    }

    /**
     * 取消正在跑的任务。
     * 关键断言有两个：状态必须是「已取消」而不是「失败」（被强杀的进程退出码是垃圾值），
     * 以及必须在几秒内结束——如果只杀父进程，孙进程会把 readLine 挂住到它自己退出为止。
     */
    private static void checkCancelRunningTask() throws Exception {
        System.out.println("[取消正在跑的任务]");
        DownloadQueue queue = newQueue("cmd", "/c",
                "start /b ping -n 20 127.0.0.1 & ping -n 20 127.0.0.1");
        DownloadTask task = queue.add("https://example.com/slow");

        queue.start();
        awaitState(task, TaskState.RUNNING, 5000);

        long start = System.currentTimeMillis();
        ok("取消正在跑的任务被接受", queue.cancel(task));
        awaitState(task, TaskState.CANCELED, 15000);
        long elapsed = System.currentTimeMillis() - start;

        is("取消后状态是已取消而不是失败", task.state(), TaskState.CANCELED);
        ok("取消后很快结束，没被孙进程挂住（实测 " + elapsed + "ms）", elapsed < 5000);
    }

    private static void checkFailureReported() throws Exception {
        System.out.println("[失败有原因]");
        DownloadQueue queue = newQueue("cmd", "/c", "exit", "3");
        DownloadTask task = queue.add("https://example.com/bad");

        queue.start();
        awaitIdle(queue);

        is("非零退出码判为失败", task.state(), TaskState.FAILED);
        ok("失败信息带上退出码：" + task.message(), task.message().contains("退出码 3"));
    }

    /**
     * 解析出来的进度要真的传到任务上。
     * 光测正则没意义——AbstractDownloader 那层包装漏转发的话，正则再对界面上也不动。
     */
    private static void checkProgressReachesTask() throws Exception {
        System.out.println("[进度转发到任务]");
        DownloadQueue queue = newQueue(new FakeDownloader(ProgressParser.YTDLP, "cmd", "/c",
                "echo [download]  45.3% of    5.16MiB at  746.36KiB/s ETA 00:07"));
        DownloadTask task = queue.add("https://example.com/p");

        queue.start();
        awaitIdle(queue);

        near("输出里的百分比传到了任务上", task.progress(), 0.453);
        is("有进度的任务仍然是成功", task.state(), TaskState.SUCCEEDED);

        // 反方向：没有进度输出的下载器（tdl）不能把进度改成 0，
        // 0 和「不知道」必须分得开，否则界面会把排队中的任务画成跑马灯
        DownloadQueue tdlLike = newQueue("cmd", "/c", "exit", "0");
        DownloadTask tdlTask = tdlLike.add("https://t.me/x");
        tdlLike.start();
        awaitIdle(tdlLike);
        near("解析不出进度时保持 -1 不被改写成 0", tdlTask.progress(), -1);
    }

    // —— 假下载器：跑本地命令，完全不碰网络 ——

    /** 把 executable 和参数固定死，URL 参数忽略 */
    private static final class FakeDownloader extends AbstractDownloader {

        private final List<String> command;
        private final ProgressParser parser;

        FakeDownloader(String... command) {
            this(ProgressParser.NONE, command);
        }

        FakeDownloader(ProgressParser parser, String... command) {
            super(null);
            this.parser = parser;
            this.command = Arrays.asList(command);
        }

        @Override
        protected ProgressParser progressParser() {
            return parser;
        }

        @Override
        public boolean supports(String url) {
            return true;
        }

        @Override
        protected Path executable() {
            return Paths.get(command.get(0));
        }

        @Override
        protected String executableKey() {
            return "fake.path";
        }

        @Override
        protected String toolName() {
            return "fake";
        }

        @Override
        protected Charset charset() {
            return StandardCharsets.UTF_8;
        }

        @Override
        protected List<String> buildArgs(String url) {
            return command.subList(1, command.size());
        }
    }

    private static DownloadQueue newQueue(String... command) {
        return newQueue(new FakeDownloader(command));
    }

    private static DownloadQueue newQueue(Downloader downloader) {
        return new DownloadQueue(new DownloaderFactory(Collections.singletonList(downloader)),
                new DownloadQueue.Sink() {
                    @Override
                    public void log(String line) {
                        System.out.println("    | " + line);
                    }

                    @Override
                    public void rowChanged() {
                        // 自检里不需要刷新界面
                    }
                });
    }

    /** 父进程活着，同时挂着一个孙进程——模拟 yt-dlp 带着 ffmpeg */
    private static Process spawnWithGrandchild(String pingCount) throws Exception {
        return new ProcessBuilder("cmd", "/c",
                "start /b ping -n " + pingCount + " 127.0.0.1"
                        + " & ping -n " + pingCount + " 127.0.0.1")
                .redirectErrorStream(true)
                .start();
    }

    private static BufferedReader reader(Process process) {
        return new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    }

    /** 把流读到 EOF，返回阻塞了多久 */
    private static long drain(BufferedReader reader) throws Exception {
        long start = System.currentTimeMillis();
        while (reader.readLine() != null) {
            // 读干净就行
        }
        return System.currentTimeMillis() - start;
    }

    private static void awaitIdle(DownloadQueue queue) throws Exception {
        long deadline = System.currentTimeMillis() + 20000;
        while (queue.isBusy() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
    }

    private static void awaitState(DownloadTask task, TaskState expected, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (task.state() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
    }

    // —— 断言 ——

    private static void ok(String what, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  PASS  " + what);
        } else {
            failed++;
            System.out.println("  FAIL  " + what);
        }
    }

    private static void is(String what, Object actual, Object expected) {
        ok(what + "（期望 " + expected + "，实际 " + actual + "）", expected.equals(actual));
    }

    private static void near(String what, double actual, double expected) {
        ok(what + "（期望 " + expected + "，实际 " + actual + "）",
                Math.abs(actual - expected) < 0.001);
    }
}
