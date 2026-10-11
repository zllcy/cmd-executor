package com.zllcy.download;

import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;

/**
 * 下载策略。
 *
 * @author zllcy
 * @date 2024-05-29 19:17
 */
public interface Downloader {

    /** 工具名，界面上显示、失败信息里带上便于排查。不用 getClass().getSimpleName()——那是类名不是工具名 */
    String name();

    /** 我能不能处理这个地址 */
    boolean supports(String url);

    /**
     * 执行下载。
     *
     * @param listener 输出与生命周期回调。命令行模式传 {@link CommandListener#CONSOLE}
     */
    CommandResult download(String url, CommandListener listener);
}
