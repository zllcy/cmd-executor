package com.zllcy.task;

/**
 * 一个下载任务的生命周期状态。
 * <p>
 * 没有单独的「取消中」状态：用户点了取消到进程真的死掉之间有几百毫秒，任务仍然是 RUNNING，
 * 界面靠 {@code isCancelRequested()} 显示「取消中…」，为此多一个枚举常量不划算。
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
