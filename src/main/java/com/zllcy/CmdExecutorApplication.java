package com.zllcy;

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
        while (true) {
            Scanner scanner = new Scanner(System.in);
            System.out.println("请输入视频地址（输入exit退出）...");
            String url = scanner.nextLine();
            if ("exit".equals(url)) {
                break;
            }
            try {
                DownloaderContext downloaderContext = new DownloaderContext();
                downloaderContext.setDownloader(DownloaderFactory.getDownloader(url));
                downloaderContext.download(url);
                System.out.println(ANSI_GREEN + url + " 下载成功..." + ANSI_RESET);
            } catch (Exception e) {
                System.out.println(ANSI_RED + url + " 下载失败..." + ANSI_RESET);
            }
        }
    }
}
