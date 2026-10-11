package com.zllcy.config;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * 配置。构造好之后状态不再变，交给各个 Downloader 共用。
 * <p>
 * 只管「怎么解释配置值」，「从哪读、怎么写」全在 {@link ConfigStore}。值来自两处，后者覆盖前者：
 * classpath 里打进 jar 的模板，加上工作目录下的同名文件（界面里改配置写的就是这份）。
 * 路径最好写正斜杠，原因见 {@code src/main/resources/config.properties} 开头那段。
 *
 * @author zllcy
 */
public final class Config {

    private static final Charset DEFAULT_OUTPUT_CHARSET = StandardCharsets.UTF_8;

    private final Path tdlExe;
    private final Path ytdlpExe;
    private final Path denoExe;
    private final Path ffmpegDir;
    private final Path outDir;
    private final Path youtubeCookies;
    private final Path bilibiliCookies;
    private final String proxy;
    private final String outputTemplate;
    private final Charset ytdlpCharset;
    private final Charset tdlCharset;
    private final List<String> warnings;

    /**
     * 包内可见而不是 private：自检要拿现造的 Properties 直接建 Config，验证「存盘 → 读回 → 解释成路径」
     * 整条链路。对外仍然只能通过 {@link #load()} 拿到实例。
     */
    Config(Properties props) {
        List<String> warnings = new ArrayList<>();
        this.tdlExe = path(props, "tdl.path");
        this.ytdlpExe = path(props, "ytdlp.path");
        this.denoExe = path(props, "ytdlp.deno");
        this.ffmpegDir = path(props, "ytdlp.ffmpeg");
        this.youtubeCookies = path(props, "ytdlp.cookies.youtube");
        this.bilibiliCookies = path(props, "ytdlp.cookies.bilibili");
        this.proxy = text(props, "proxy.url");
        this.outputTemplate = orDefault(text(props, "output.template"), "%(title)s [%(id)s].%(ext)s");
        this.ytdlpCharset = charset(props, "ytdlp.charset", DEFAULT_OUTPUT_CHARSET, warnings);
        this.tdlCharset = charset(props, "tdl.charset", DEFAULT_OUTPUT_CHARSET, warnings);
        this.outDir = outDir(props);
        this.warnings = List.copyOf(warnings);
    }

    public static Config load() {
        return load(ConfigStore.standard());
    }

    /** 用指定的 store 加载。界面里注入过 store 就必须走这个，否则重新加载会绕开它读到别处去 */
    public static Config load(ConfigStore store) {
        return new Config(store.effective());
    }

    /**
     * 加载过程中攒下来的问题（目前只有字符集配错这一种）。不在这里打印：Config 既不知道前端是
     * 命令行还是界面，也不知道自己在哪个线程上被建——谁加载谁负责送到用户看得见的地方。
     */
    public List<String> warnings() {
        return warnings;
    }

    /**
     * 该站点用哪个 cookies 文件。没有配置、或者文件不存在时返回 null（不带 cookies 继续下载）。
     *
     * @param warn 文件配了却不在时说话的口子。走调用方给的通道而不是自己打印——这个方法是在
     *             worker 线程上下载途中被调的。<b>不许抛异常</b>：抛上去会被兜成「内部错误」判失败
     */
    public Path cookieFor(String host, Consumer<String> warn) {
        Objects.requireNonNull(warn, "warn");
        Path file = cookiesOf(host);
        if (file == null) {
            return null;
        }
        if (!Files.isRegularFile(file)) {
            warn.accept("[提示] cookies 文件不存在，本次不带 cookies: " + file);
            return null;
        }
        return file;
    }

    private Path cookiesOf(String host) {
        if (host == null) {
            return null;
        }
        if (hostMatches(host, "youtube.com") || hostMatches(host, "youtu.be")
                || hostMatches(host, "youtube-nocookie.com")) {
            return youtubeCookies;
        }
        if (hostMatches(host, "bilibili.com") || hostMatches(host, "b23.tv")) {
            return bilibiliCookies;
        }
        return null;
    }

    /** 按主机名匹配，不用 {@code url.contains(...)}——后者会把路径或查询参数里带 "youtube" 的也算上 */
    private static boolean hostMatches(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private static Path outDir(Properties props) {
        Path configured = path(props, "download.dir");
        return configured != null ? configured
                : Paths.get(System.getProperty("user.home"), "Downloads", "cmd-executor");
    }

    private static String text(Properties props, String key) {
        String value = props.getProperty(key);
        return value == null ? null : value.trim();
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** 空值返回 null，表示「关闭这个选项」 */
    private static Path path(Properties props, String key) {
        String value = text(props, key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        return Paths.get(value).toAbsolutePath().normalize();
    }

    private static Charset charset(Properties props, String key, Charset fallback, List<String> warnings) {
        String value = text(props, key);
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        try {
            return Charset.forName(value);
        } catch (IllegalArgumentException e) {
            // 不打印，攒进 warnings 交给加载方（见 warnings() 的说明）
            warnings.add("[警告] " + key + " 的值 " + value + " 不是有效字符集，改用 " + fallback.name());
            return fallback;
        }
    }

    public Path tdlExe() {
        return tdlExe;
    }

    public Path ytdlpExe() {
        return ytdlpExe;
    }

    public Path denoExe() {
        return denoExe;
    }

    public Path ffmpegDir() {
        return ffmpegDir;
    }

    public Path outDir() {
        return outDir;
    }

    public String proxy() {
        return proxy;
    }

    public String outputTemplate() {
        return outputTemplate;
    }

    public Charset ytdlpCharset() {
        return ytdlpCharset;
    }

    public Charset tdlCharset() {
        return tdlCharset;
    }
}
