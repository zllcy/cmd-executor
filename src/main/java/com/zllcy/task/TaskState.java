package com.zllcy.task;

/**
 * 一个下载任务的生命周期状态。
 * <p>
 * 没有「取消中」这个状态：从取消到进程真正退出之间任务仍是 RUNNING，
 * 界面靠 {@code isCancelRequested()} 显示成「取消中…」。
 *
 * @author zllcy
 */
public enum TaskState {

    QUEUED("排队中"),
    RUNNING("下载中"),
    SUCCEEDED("已完成"),
    FAILED("失败"),
    CANCELED("已取消");

    private final String label;

    TaskState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 已经不会再变化了 */
    public boolean isFinished() {
        return this != QUEUED && this != RUNNING;
    }
}
