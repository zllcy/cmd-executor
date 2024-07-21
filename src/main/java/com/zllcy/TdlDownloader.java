package com.zllcy;

import java.util.ArrayList;
import java.util.List;

/**
 * @author zllcy
 * @date 2024-05-29 19:18
 */
public class TdlDownloader implements Downloader{

    @Override
    public int download(String url) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("tdl");
        command.add("dl");
        command.add("-n");
        command.add("quickstart");
        command.add("-u");
        command.add(url);
        command.add("--proxy");
        command.add(Constants.PROXY_URL);
        return CmdExecutorUtil.ExecuteCommand(command);
    }
}
