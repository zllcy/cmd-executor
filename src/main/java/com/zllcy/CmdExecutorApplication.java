package com.zllcy;

import com.zllcy.config.Config;
import com.zllcy.download.DownloaderContext;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CommandResult;

import java.util.Scanner;

/**
 * 命令行入口。图形界面的入口是 {@link com.zllcy.ui.UiApplication}。
 * <p>
 * 这一层的 {@code System.out} 是刻意的：控制台就是它的界面。
 *
 * @author zllcy
 */
public class CmdExecutorApplication {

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

        // 配置里能凑合用的毛病（目前只有字符集写错）在这里说。界面那边走日志区，见 DownloadFrame
        for (String warning : config.warnings()) {
            System.out.println(warning);
        }

        DownloaderFactory factory = new DownloaderFactory(config);
        DownloaderContext context = new DownloaderContext();

        System.out.println("请输入视频地址（输入exit退出）...");
        // 整个会话只建一次 Scanner：每轮 new 一个会反复把 System.in 包上新缓冲区，
        // 粘贴多行时第二行以后可能被上一轮的吞掉。hasNextLine() 让 Ctrl+Z / 管道结束能正常退出。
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

                // 成败只看退出码：原来跑完就打印「下载成功」，失败也报成功，很容易误以为文件已经下好了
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
