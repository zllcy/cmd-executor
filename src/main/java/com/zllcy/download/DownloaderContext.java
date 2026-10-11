package com.zllcy.download;

import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;

/**
 * @author zllcy
 * @date 2024-05-29 19:24
 */
public class DownloaderContext {

    private Downloader downloader;

    public void setDownloader(Downloader downloader) {
        this.downloader = downloader;
    }

    /** 命令行模式：输出直接打到控制台 */
    public CommandResult download(String url) {
        return downloader.download(url, CommandListener.CONSOLE);
    }
}
