package com.zllcy;

import java.util.Arrays;
import java.util.List;

/**
 * @author zllcy
 * @date 2024-05-29 19:48
 */
public class DownloaderFactory {

    /** 有序：兜底的放最后 */
    private final List<Downloader> downloaders;

    public DownloaderFactory(Config config) {
        this.downloaders = Arrays.asList(
                new TdlDownloader(config),
                new YtdlpDownloader(config));
    }

    public Downloader getDownloader(String url) {
        for (Downloader downloader : downloaders) {
            if (downloader.supports(url)) {
                return downloader;
            }
        }
        // YtdlpDownloader.supports 恒为 true，正常走不到这里
        return downloaders.get(downloaders.size() - 1);
    }
}
