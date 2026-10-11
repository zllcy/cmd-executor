package com.zllcy.task;

/**
 * 队列里的一条下载任务。
 * <p>
 * 字段是 volatile 而不是「只在 EDT 上改」：worker 线程写，界面线程读。界面不会出现「表格先显示
 * 失败、日志才迟到」的错序，靠的是 {@link DownloadQueue.Sink} 把日志和刷新投到同一出口串行处理。
 * <p>
 * 不要覆写 {@code equals}——{@link DownloadQueue} 取消排队中的任务用的是 {@code Queue.remove(Object)}，
 * 靠的正是身份比较。
 *
 * @author zllcy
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

    /** 重试用：把上一次运行的残留清干净，回到排队中。只有 DownloadQueue 确认过状态之后才准调 */
    void markQueued() {
        this.state = TaskState.QUEUED;
        this.progress = -1;
        this.message = "";
        // 取消标记必须一起清：不清的话下一轮收尾又会判成「已取消」，界面上的「取消中…」也会复活。
        // 敢清是因为上一轮那一刀抓的是旧 Process 对象，碰不到新一轮起的进程
        this.cancelRequested = false;
    }
}
