package com.zllcy.download;

import com.zllcy.config.Config;
import com.zllcy.process.ProgressParser;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 通用站点下载器，调用 yt-dlp。tdl 处理不了的都落到这里。
 *
 * @author zllcy
 */
public class YtdlpDownloader extends AbstractDownloader {

    public YtdlpDownloader(Config config) {
        super(config);
    }

    /** 兜底：恒为 true */
    @Override
    public boolean supports(String url) {
        return true;
    }

    @Override
    protected Path executable() {
        return config.ytdlpExe();
    }

    @Override
    protected String executableKey() {
        return "ytdlp.path";
    }

    @Override
    protected String toolName() {
        return "yt-dlp";
    }

    @Override
    protected ProgressParser progressParser() {
        return ProgressParser.YTDLP;
    }

    @Override
    protected Charset charset() {
        return config.ytdlpCharset();
    }

    @Override
    protected List<String> buildArgs(String url, Consumer<String> warn) {
        List<String> args = new ArrayList<>();

        // yt-dlp 默认按系统 ANSI 代码页往管道写（中文系统是 GBK）；指定成与 Java 端解码一致的字符集，
        // 两边才不会对不上，回退成 GBK 也只改配置
        args.add("--encoding");
        args.add(config.ytdlpCharset().name());

        // 进度默认用 \r 回写同一行，而 readLine() 把 \r 也当行终止符，会读成一堆碎行
        args.add("--newline");

        if (config.denoExe() != null) {
            opt(args, "--js-runtimes", "deno:" + config.denoExe());
        }
        opt(args, "--ffmpeg-location", config.ffmpegDir());
        opt(args, "--proxy", config.proxy());
        // 站点不匹配或文件不存在时都不加这个参数：裸的 --cookies 会让 yt-dlp 直接报错中止
        //（文件不在时 cookieFor 会走 warn 提示）
        opt(args, "--cookies", config.cookieFor(Urls.hostOf(url), warn));

        // bv*+ba/b 而非 bestvideo+bestaudio：后者要求站点有独立音视频流，
        // 只有单文件格式的站点会直接报 Requested format is not available
        args.add("-f");
        args.add("bv*+ba/b");
        args.add("--merge-output-format");
        args.add("mp4");
        args.add("--embed-thumbnail");
        args.add("--write-thumbnail");

        opt(args, "-P", config.outDir());
        args.add("-o");
        args.add(config.outputTemplate());

        args.add(url);
        return args;
    }
}
