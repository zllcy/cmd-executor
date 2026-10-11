package com.zllcy.task;

/**
 * 队列里的一条下载任务。
 * <p>
 * 字段是 volatile 而不是「只在 EDT 上改」：worker 线程写，界面线程读。
 * 界面之所以不会出现「表格先显示失败、日志才迟到」这种错序，
 * 靠的是 {@link DownloadQueue.Sink} 把日志和刷新投递到同一个出口串行处理，
 * 而不是靠限制谁能写。
 * <p>
 * 不要覆写 {@code equals}——{@link DownloadQueue} 取消排队中的任务时用
 * {@code BlockingQueue.remove(Object)}，靠的正是这里的身份比较。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class DownloadTask {

    private final int seq;
    private final String url;
    private final String tool;

    private volatile TaskState state = TaskState.QUEUED;

    /** 0.0 ~ 1.0；负数表示解析不出进度（比如 tdl），界面显示不确定进度条 */
    private volatile double progress = -1;

    /** 失败原因等，显示在「说明」列 */
    private volatile String message = "";

    // —— 唯二真正跨线程双向共享的字段 ——

    /** 用户是否点过取消。写入方是 EDT，读取方是 worker 线程 */
    private volatile boolean cancelRequested;

    /** 当前子进程。写入方是 worker 线程（onStarted），读取方是 EDT（取消时杀进程） */
    private volatile Process process;

    DownloadTask(int seq, String url, String tool) {
        this.seq = seq;
        this.url = url;
        this.tool = tool;
    }

    public int seq() {
        return seq;
    }

    public String url() {
        return url;
    }

    public String tool() {
        return tool;
    }

    public TaskState state() {
        return state;
    }

    public double progress() {
        return progress;
    }

    public String message() {
        return message;
    }

    public boolean isFinished() {
        return state.isFinished();
    }

    /** 用户点过取消，但进程可能还没死透；界面据此把「下载中」显示成「取消中…」 */
    public boolean isCancelRequested() {
        return cancelRequested;
    }

    public Process process() {
        return process;
    }

    public void requestCancel() {
        this.cancelRequested = true;
    }

    public void setProcess(Process process) {
        this.process = process;
    }

    public void setProgress(double progress) {
        this.progress = progress;
    }

    void markRunning() {
        this.state = TaskState.RUNNING;
    }

    void markSucceeded() {
        this.state = TaskState.SUCCEEDED;
        this.message = "";
    }

    void markFailed(String reason) {
        this.state = TaskState.FAILED;
        this.message = reason;
    }

    void markCanceled() {
        this.state = TaskState.CANCELED;
        this.message = "已取消";
    }
}
