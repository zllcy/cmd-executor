package com.zllcy;

import com.zllcy.config.Config;
import com.zllcy.download.DownloaderContext;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CommandResult;

import java.util.Scanner;

/**
 * @author zllcy
 * @date 2024-05-29 19:12
 */
public class CmdExecutorApplication {

    // ANSI escape codes for coloring text in the console
    public static final String ANSI_RESET = "\u001B[0m";
    public static final String ANSI_RED = "\u001B[31m";
    public static final String ANSI_GREEN = "\u001B[32m";

    public static void main(String[] args) {
        Config config;
        try {
            config = Config.load();
        } catch (IllegalStateException e) {
            System.out.println(ANSI_RED + "配置加载失败: " + e.getMessage() + ANSI_RESET);
            return;
        }

        DownloaderFactory factory = new DownloaderFactory(config);
        DownloaderContext context = new DownloaderContext();

        System.out.println("请输入视频地址（输入exit退出）...");
        // 整个会话只建一次 Scanner。原来每轮都 new 一个，会反复把 System.in 包上新的缓冲区，
        // 粘贴多行内容时第二行以后可能被上一轮的缓冲区吞掉。
        // 用 hasNextLine() 做条件，Ctrl+Z / 管道结束时能正常退出。
        try (Scanner scanner = new Scanner(System.in)) {
            while (scanner.hasNextLine()) {
                String url = scanner.nextLine().trim();
                if (url.isEmpty()) {
                    continue;
                }
                if ("exit".equals(url)) {
                    break;
                }

                context.setDownloader(factory.getDownloader(url));
                CommandResult result = context.download(url);

                // 成败只看退出码。原来是跑完就打印「下载成功」，
                // 结果下载失败也报成功，很容易误以为文件已经下好了。
                if (result.ok()) {
                    System.out.println(ANSI_GREEN + url + " 下载成功..." + ANSI_RESET);
                } else {
                    System.out.println(ANSI_RED + url + " 下载失败（" + result.describe() + "）- "
                            + result.reason() + ANSI_RESET);
                }
            }
        }
    }
}
