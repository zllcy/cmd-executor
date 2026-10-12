package com.zllcy.download;

import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;

/**
 * 命令行模式下当前选中的下载器，输出固定走 {@link CommandListener#CONSOLE}
 * （界面那边由 {@code DownloadQueue} 直接调 download()）。
 *
 * @author zllcy
 */
public class DownloaderContext {

    private Downloader downloader;

    public void setDownloader(Downloader downloader) {
        this.downloader = downloader;
    }

    public CommandResult download(String url) {
        return downloader.download(url, CommandListener.CONSOLE);
    }
}
