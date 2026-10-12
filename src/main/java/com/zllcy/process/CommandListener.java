package com.zllcy.process;

/**
 * 子进程执行过程中的事件回调。命令行走它打到控制台，界面走它送进日志区；
 * {@link #onStarted} 交出进程句柄，供取消时杀进程。
 *
 * @author zllcy
 */
public interface CommandListener {

    /** 命令行模式：直接打到控制台 */
    CommandListener CONSOLE = line -> System.out.println(line);

    /** 日志多了一行：子进程输出（stderr 已并入 stdout），或下载器自己发的话 */
    void onOutput(String line);

    /** 进度变化 0.0 ~ 1.0；解析不出时不会调用（不传 0，0 和「未知」必须区分得开） */
    default void onProgress(double fraction) {
    }

    /** 进程已启动；要支持取消就在这里保存 Process */
    default void onStarted(Process process) {
    }
}
