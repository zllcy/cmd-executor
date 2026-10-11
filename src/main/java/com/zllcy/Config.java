package com.zllcy;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * 配置。不可变，只有 getter，构造好之后交给各个 Downloader。
 * <p>
 * 加载顺序（后者覆盖前者）：
 * <ol>
 *     <li>classpath 里的 config.properties（打进了 jar，默认值）</li>
 *     <li>工作目录下的 config.properties（可选，换机器跑 jar 时用，不必重新打包）</li>
 * </ol>
 * 注意配置文件里的路径要写正斜杠，原因见文件内的注释说明。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class Config {

    private static final String RESOURCE_PATH = "/config.properties";
    private static final String LOCAL_FILE = "config.properties";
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

    private Config(Properties props) {
        this.tdlExe = path(props, "tdl.path");
        this.ytdlpExe = path(props, "ytdlp.path");
        this.denoExe = path(props, "ytdlp.deno");
        this.ffmpegDir = path(props, "ytdlp.ffmpeg");
        this.youtubeCookies = path(props, "ytdlp.cookies.youtube");
        this.bilibiliCookies = path(props, "ytdlp.cookies.bilibili");
        this.proxy = text(props, "proxy.url");
        this.outputTemplate = orDefault(text(props, "output.template"), "%(title)s [%(id)s].%(ext)s");
        this.ytdlpCharset = charset(props, "ytdlp.charset", DEFAULT_OUTPUT_CHARSET);
        this.tdlCharset = charset(props, "tdl.charset", DEFAULT_OUTPUT_CHARSET);
        this.outDir = outDir(props);
    }

    public static Config load() {
        Properties props = new Properties();
        readResource(props);
        readLocalFile(props);
        return new Config(props);
    }

    /**
     * 读取 classpath 里的默认配置。
     * 必须用 Reader 包一层：Properties.load(InputStream) 按 ISO-8859-1 解码，中文注释会乱码。
     */
    private static void readResource(Properties props) {
        try (InputStream in = Config.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                return;
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取内置 config.properties 失败: " + e.getMessage(), e);
        }
    }

    private static void readLocalFile(Properties props) {
        Path file = Paths.get(LOCAL_FILE).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException("读取 " + file + " 失败: " + e.getMessage(), e);
        }
    }

    /**
     * 该站点用哪个 cookies 文件。没有配置、或者文件不存在时返回 null（不带 cookies 继续下载）。
     */
    public Path cookieFor(String host) {
        Path file = cookiesOf(host);
        if (file == null) {
            return null;
        }
        if (!Files.isRegularFile(file)) {
            System.out.println("[提示] cookies 文件不存在，本次不带 cookies: " + file);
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

    /**
     * 按主机名匹配，不用 url.contains(...)——后者会把带 "youtube" 的路径或查询参数也算上。
     */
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

    private static Charset charset(Properties props, String key, Charset fallback) {
        String value = text(props, key);
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        try {
            return Charset.forName(value);
        } catch (IllegalArgumentException e) {
            System.out.println("[警告] " + key + " 的值 " + value + " 不是有效字符集，改用 " + fallback.name());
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
