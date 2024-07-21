package com.zllcy;

/**
 * @author zllcy
 * @date 2024-05-29 19:24
 */
public class DownloaderContext {

    private Downloader downloader;

    public void setDownloader(Downloader downloader) {
        this.downloader = downloader;
    }

    public int download(String url) throws Exception {
        return downloader.download(url);
    }
}
