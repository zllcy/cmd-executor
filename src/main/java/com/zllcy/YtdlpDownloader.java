package com.zllcy;

import java.util.ArrayList;
import java.util.List;

/**
 * @author zllcy
 * @date 2024-05-29 19:19
 */
public class YtdlpDownloader implements Downloader{

    @Override
    public void download(String url) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("yt-dlp.exe");
        command.add(url);
        command.add("--proxy");
        command.add(Constants.PROXY_URL);
        command.add("--merge-output-format");
        command.add("mp4/mkv");
        CmdExecutorUtil.ExecuteCommand(command);
    }
}
