package com.zllcy.download;

import com.zllcy.config.Config;

import java.util.Arrays;
import java.util.List;

/**
 * 按地址挑下载器：按顺序问每个下载器 {@code supports()}，第一个认领的胜出。
 *
 * @author zllcy
 */
public class DownloaderFactory {

    /** 有序：兜底的放最后 */
    private final List<Downloader> downloaders;

    public DownloaderFactory(Config config) {
        this(Arrays.asList(
                new TdlDownloader(config),
                new YtdlpDownloader(config)));
    }

    /** 直接指定下载器列表。加站点时用它，自检时也用它注入假下载器 */
    public DownloaderFactory(List<Downloader> downloaders) {
        this.downloaders = downloaders;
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
