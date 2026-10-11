package com.zllcy.task;

import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CmdExecutorUtil;
import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 下载队列：单线程串行消费，一次跑一个任务。
 * <p>
 * 串行是刻意的，不是偷懒：并发下载会让带宽互相争抢、日志交错、取消语义复杂一个数量级，
 * 而队列真正要解决的问题是「一次粘一批地址，不用守着」，串行就够了。
 * <p>
 * 这个类不依赖任何 Swing 类型，可以脱离界面单独验证状态机。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class DownloadQueue {

    /**
     * 队列往界面上投递的事件出口。
     * <p>
     * 日志和「表格需要刷新」必须走同一个出口：如果日志走缓冲区、刷新走 invokeLater，
     * 刷新会插到还没冲刷的日志前面，界面就会出现「表格已经显示失败、日志还在滚进度」的错序。
     */
    public interface Sink {

        void log(String line);

        void rowChanged();
    }

    /**
     * 不是 final：界面里改完配置要能整份换掉它（见 {@link #setFactory}）。
     * volatile 就够了——两个读点（{@code add} 在 EDT、{@code execute} 在 worker）
     * 各自读一次拿到一个完整一致的引用，不需要额外的锁。
     */
    private volatile DownloaderFactory factory;
    private final Sink sink;
    private final BlockingQueue<DownloadTask> queue = new LinkedBlockingQueue<>();
    private final AtomicInteger counter = new AtomicInteger();

    /** 杀进程要起 taskkill，不占 EDT。单线程 daemon，关窗时不会吊住 JVM */
    private final ExecutorService killer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "download-killer");
        thread.setDaemon(true);
        return thread;
    });

    private volatile Thread worker;
    private volatile DownloadTask running;

    public DownloadQueue(DownloaderFactory factory, Sink sink) {
        this.factory = factory;
        this.sink = sink;
    }

    /**
     * 换一份下载器工厂。界面里改完配置走这里，不用重启。
     * <p>
     * 影响范围：正在下载的那个任务已经拿到自己的下载器了，不受影响；
     * 排队中还没开始的任务，轮到它时会用新工厂。
     */
    public void setFactory(DownloaderFactory factory) {
        this.factory = factory;
    }

    /** 加入队列但不启动。点击「开始」之前一直停在「排队中」 */
    public DownloadTask add(String url) {
        DownloadTask task = new DownloadTask(
                counter.incrementAndGet(), url, factory.getDownloader(url).name());
        queue.add(task);
        sink.rowChanged();
        return task;
    }

    /** 启动消费线程。重复调用无效果 */
    public synchronized void start() {
        if (worker != null) {
            return;
        }
        worker = new Thread(this::runLoop, "download-worker");
        // daemon：关窗时即使 worker 没来得及退出，也不会把 JVM 吊住。
        // 子进程由关窗流程和 shutdown hook 显式杀掉，不依赖线程类型。
        worker.setDaemon(true);
        worker.start();
    }

    public boolean isStarted() {
        return worker != null;
    }

    /** 还有没跑完的任务（含排队中的） */
    public boolean isBusy() {
        return running != null || !queue.isEmpty();
    }

    /**
     * 取消一个任务。
     *
     * @return 是否接受（已结束的任务返回 false）
     */
    public boolean cancel(DownloadTask task) {
        TaskState state = task.state();

        if (state == TaskState.QUEUED) {
            // 先标状态再摘队列：万一 worker 正好在这两句之间 take 走了它，
            // runLoop 里那次复查会看到状态已经不是 QUEUED 而跳过
            task.markCanceled();
            queue.remove(task);
            sink.log("----- #" + task.seq() + " 已取消（还没开始）-----");
            sink.rowChanged();
            return true;
        }

        if (state == TaskState.RUNNING) {
            task.requestCancel();
            Process process = task.process();
            // process 为 null 说明进程还没起来（或已经结束）。
            // 前一种情况下 onStarted 里会复查 cancelRequested 补上这一刀，不会漏杀。
            if (process != null) {
                killer.execute(() -> CmdExecutorUtil.killTree(process));
            }
            sink.rowChanged();
            return true;
        }

        return false;
    }

    /** 取消所有未完成的任务，返回取消掉的个数 */
    public int cancelAll() {
        // 先摘干净再逐个取消：直接遍历 queue 的同时 remove 会抛 ConcurrentModificationException
        List<DownloadTask> queued = new ArrayList<>();
        queue.drainTo(queued);
        for (DownloadTask task : queued) {
            task.markCanceled();
        }

        int count = queued.size();
        DownloadTask current = running;
        if (current != null && cancel(current)) {
            count++;
        }
        sink.rowChanged();
        return count;
    }

    /**
     * 同步杀掉正在跑的进程。给关窗流程和 shutdown hook 用——
     * 那时候 JVM 正在关闭，不能再用线程池了，必须当场杀完。
     */
    public void killRunningNow() {
        DownloadTask current = running;
        if (current == null) {
            return;
        }
        current.requestCancel();
        CmdExecutorUtil.killTree(current.process());
    }

    public void shutdownNow() {
        cancelAll();
        killRunningNow();
        Thread thread = worker;
        if (thread != null) {
            thread.interrupt();
        }
        killer.shutdownNow();
    }

    private void runLoop() {
        try {
            while (true) {
                DownloadTask task = queue.take();
                // take 和 execute 之间用户可能取消了，必须在这里再查一次状态
                if (task.state() != TaskState.QUEUED) {
                    continue;
                }
                execute(task);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void execute(DownloadTask task) {
        running = task;
        task.markRunning();
        sink.log("===== #" + task.seq() + " 开始（" + task.tool() + "）: " + task.url() + " =====");
        sink.rowChanged();

        CommandResult result;
        try {
            result = factory.getDownloader(task.url()).download(task.url(), listenerFor(task));
        } catch (RuntimeException e) {
            // 下载器内部出意外也不能让 worker 线程死掉——那样整个队列就永远停摆了
            result = CommandResult.notLaunched("内部错误: " + e);
        }
        task.setProcess(null);

        // 终态在这里钉死，不看退出码：被强杀的进程退出码是垃圾值（Windows 上通常是 1），
        // 拿它判断成败会把「用户主动取消」显示成「失败」
        if (task.isCancelRequested()) {
            task.markCanceled();
            sink.log("----- #" + task.seq() + " 已取消 -----");
        } else if (result.ok()) {
            task.markSucceeded();
            sink.log("----- #" + task.seq() + " 完成 -----");
        } else {
            task.markFailed(result.describe() + " - " + result.reason());
            sink.log("----- #" + task.seq() + " 失败（" + result.describe() + "）- "
                    + result.reason() + " -----");
        }

        running = null;
        sink.rowChanged();
    }

    private CommandListener listenerFor(DownloadTask task) {
        return new CommandListener() {

            @Override
            public void onOutput(String line) {
                sink.log(line);
            }

            @Override
            public void onProgress(double fraction) {
                task.setProgress(fraction);
                sink.rowChanged();
            }

            @Override
            public void onStarted(Process process) {
                task.setProcess(process);
                // 封住「进程已经起来，但 EDT 还没拿到 Process 就点了取消」这个窗口。
                // 那一瞬间 task.process() 还是 null，cancel() 里会变成空操作，这里补上。
                if (task.isCancelRequested()) {
                    CmdExecutorUtil.killTree(process);
                }
            }
        };
    }
}
