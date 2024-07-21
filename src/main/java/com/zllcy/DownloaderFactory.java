package com.zllcy;

/**
 * @author zllcy
 * @date 2024-05-29 19:48
 */
public class DownloaderFactory {
    public static Downloader getDownloader(String url) {
        if (url.startsWith("https://t.me")) {
            return new TdlDownloader();
        }
        return new YtdlpDownloader();
    }
}
