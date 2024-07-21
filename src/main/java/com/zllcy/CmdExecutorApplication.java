package com.zllcy;

/**
 * @author zllcy
 * @date 2024-05-29 19:12
 */
public class CmdExecutorApplication {

    public static void main(String[] args) throws Exception {
        String url = args[0];
        DownloaderContext downloaderContext = new DownloaderContext();
        downloaderContext.setDownloader(DownloaderFactory.getDownloader(url));
        downloaderContext.download(url);
    }
}
