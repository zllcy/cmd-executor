package com.zllcy.process;

/**
 * 子进程执行过程中的事件回调。命令行模式用它把输出打到控制台；界面用它送进日志区，
 * 并通过 {@link #onStarted} 拿到进程句柄，好在用户点「取消」时杀进程。
 *
 * @author zllcy
 */
public interface CommandListener {

    /** 命令行模式：直接打到控制台，行为与加这个接口之前完全一致 */
    CommandListener CONSOLE = line -> System.out.println(line);

    /**
     * 这个任务的日志流多了一行。绝大多数是子进程输出（stderr 已重定向进 stdout）；
     * 下载器在动手之前要说的话也从这里走（比如「cookies 文件不在，这次不带」）。
     */
    void onOutput(String line);

    /**
     * 进度变化，0.0 ~ 1.0。解析不出时根本不会调用，而不是传 0——0 和「不知道」必须区分得开。
     */
    default void onProgress(double fraction) {
    }

    /** 进程已启动。要取消的话在这里保存 Process */
    default void onStarted(Process process) {
    }
}
