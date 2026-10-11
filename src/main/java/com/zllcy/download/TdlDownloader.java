package com.zllcy.download;

import com.zllcy.config.Config;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Telegram 下载器，调用 tdl。
 *
 * @author zllcy
 */
public class TdlDownloader extends AbstractDownloader {

    private static final List<String> HOSTS = Arrays.asList("t.me", "telegram.me");

    public TdlDownloader(Config config) {
        super(config);
    }

    /**
     * 按主机名精确匹配。不用 startsWith("https://t.me")：那样会漏掉 http:// 和无协议头，
     * 又会把 t.me.evil.com 误判成 Telegram。
     */
    @Override
    public boolean supports(String url) {
        String host = Urls.hostOf(url);
        if (host == null) {
            return false;
        }
        for (String domain : HOSTS) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected Path executable() {
        return config.tdlExe();
    }

    @Override
    protected String executableKey() {
        return "tdl.path";
    }

    @Override
    protected String toolName() {
        return "tdl";
    }

    // progressParser 不覆写：tdl 没有任何机器可读的进度输出，界面上只能显示不确定进度条

    @Override
    protected Charset charset() {
        return config.tdlCharset();
    }

    // warn 不用：tdl 这边没有 cookies 那一套，拼参数时无话可说
    @Override
    protected List<String> buildArgs(String url, Consumer<String> warn) {
        List<String> args = new ArrayList<>();
        args.add("dl");
        args.add("-u");
        // tdl 需要带协议头的完整链接，补一下（URL 已经是完整的就不动）
        args.add(Urls.normalize(url));
        opt(args, "--proxy", config.proxy());
        return args;
    }
}
