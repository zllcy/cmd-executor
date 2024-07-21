package com.zllcy;

import java.util.ArrayList;
import java.util.List;

/**
 * @author zllcy
 * @date 2024-05-29 19:19
 */
public class YtdlpDownloader implements Downloader{

    @Override
    public int download(String url) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("yt-dlp");
        command.add("-f");
        command.add("bestvideo+bestaudio");
        command.add(url);
        command.add("--proxy");
        command.add(Constants.PROXY_URL);
        command.add("--merge-output-format");
        command.add("mp4");
        command.add("--embed-thumbnail");
        command.add("--write-thumbnail");
        command.add("--cookies-from-browser");
        command.add("safari");
        command.add("--output");
        command.add("/Users/zhanglinglong/Downloads/cmd-executor/yt-dlp/%(title)s [%(id)s].%(ext)s");
        return CmdExecutorUtil.ExecuteCommand(command);
    }
}
