package com.zllcy.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * 配置的读写。{@link Config} 是纯值对象，所有碰文件的事都在这里。
 * <p>
 * 两层结构，后者覆盖前者：classpath 里打进 jar 的模板，然后工作目录下的同名文件。
 * 界面上的「配置」对话框改的是第二层——模板里全是本机路径，不该被改动，
 * 也不适合分享给别人。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class ConfigStore {

    private static final String RESOURCE_PATH = "/config.properties";
    private static final String LOCAL_FILE = "config.properties";

    /** 一个分组。既决定写文件时的顺序，也决定配置对话框里的分组，所以两处不会各说各话 */
    public static final class Section {

        private final String title;
        private final List<String> keys;

        Section(String title, String... keys) {
            this.title = title;
            this.keys = Collections.unmodifiableList(java.util.Arrays.asList(keys));
        }

        public String title() {
            return title;
        }

        public List<String> keys() {
            return keys;
        }
    }

    public static final List<Section> SECTIONS = List.of(
            new Section("外部工具路径", "tdl.path", "ytdlp.path", "ytdlp.deno", "ytdlp.ffmpeg"),
            new Section("网络", "proxy.url"),
            new Section("下载", "download.dir", "output.template"),
            new Section("Cookies", "ytdlp.cookies.youtube", "ytdlp.cookies.bilibili"),
            new Section("输出编码", "ytdlp.charset", "tdl.charset"));

    /** 本工具认识的键。之外的一律原样保留，不删不改 */
    public static final List<String> KEYS = allKeys();

    /** 保存的结果。调用方据此决定跟用户说什么 */
    public enum Outcome {
        /** 和现有内容一模一样，一个字节都没写 */
        UNCHANGED,
        /** 已写入 */
        WRITTEN,
        /** 所有项都等于内置默认，覆盖文件已删除 */
        REMOVED
    }

    private final Path localFile;

    /** 工作目录下的 config.properties。命令行和界面都用这个 */
    public static ConfigStore standard() {
        return new ConfigStore(Paths.get(LOCAL_FILE));
    }

    /**
     * 指定覆盖文件的位置。
     * 自检用它指向临时目录——绝不能让测试写到真正的 ./config.properties 上。
     */
    public ConfigStore(Path localFile) {
        this.localFile = localFile.toAbsolutePath().normalize();
    }

    /** 覆盖文件的绝对路径。对话框里会显示出来，让用户知道改的东西写到哪去了 */
    public Path localPath() {
        return localFile;
    }

    /** classpath 模板里的原始值。不做路径解析，也不填默认值——界面要显示的就是「文件里写的什么」 */
    public Properties base() {
        Properties props = new Properties();
        // getResourceAsStream 而不是 Files：这份在 jar 里，不是磁盘上的文件。
        // 必须包一层 Reader：Properties.load(InputStream) 按 ISO-8859-1 解码，中文注释会乱码
        try (InputStream in = ConfigStore.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                // 这里返回空对象的话，界面 11 个框全是空的、下载器拿到的路径全是 null，
                // 一路安静地坏下去，看着像「默认配置没显示出来」。宁可当场说清楚。
                // 最常见的成因：只跑了 javac（它不复制资源），或者 IDEA 没把
                // src/main/resources 复制到输出目录
                throw new IllegalStateException("classpath 里找不到 " + RESOURCE_PATH
                        + "（内置默认配置）。确认输出目录下有这个文件——"
                        + "IDEA 里 Build → Rebuild Project，命令行构建要额外拷一次资源");
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取内置 config.properties 失败: " + e.getMessage(), e);
        }
        return props;
    }

    /** 本地覆盖文件的内容。不存在就是空的，不算错误 */
    public Properties local() {
        Properties props = new Properties();
        if (!Files.isRegularFile(localFile)) {
            return props;
        }
        try {
            props.load(new StringReader(stripBom(Files.readString(localFile, StandardCharsets.UTF_8))));
        } catch (IOException | IllegalArgumentException e) {
            // IllegalArgumentException 是 Properties 对畸形的 Unicode 转义（反斜杠 + u）抛的。
            // 不接住的话它是个运行时异常，命令行那边只 catch IllegalStateException，
            // 用户看到的就是从 main 里甩出来的一坨堆栈
            throw new IllegalStateException("读取 " + localFile + " 失败: " + e.getMessage(), e);
        }
        return props;
    }

    /**
     * 去掉 UTF-8 BOM。记事本存 UTF-8 会带上它，而 Properties 会把它并进第一个键名里
     * （{@code tdl.path} 变成 {@code ﻿tdl.path}），那个键就永远匹配不上，用户配了也不生效。
     */
    private static String stripBom(String text) {
        // 用 (char) 0xFEFF 而不是字面量：BOM 在编辑器里是不可见字符，
        // 而 Java 源码里的 Unicode 转义会在词法分析之前就被处理掉——注释里也躲不过，
        // 写成转义序列反而更容易踩坑，直接写码点最稳
        return !text.isEmpty() && text.charAt(0) == (char) 0xFEFF
                ? text.substring(1) : text;
    }

    /** 真正生效的值：本地覆盖文件盖在模板上面 */
    public Properties effective() {
        Properties merged = new Properties();
        merged.putAll(base());
        merged.putAll(local());
        return merged;
    }

    /**
     * 保存。
     * <p>
     * 只写与内置默认不同的项——全都一样就不写文件。否则第一次点保存就会生成一个覆盖文件，
     * 从此模板怎么改都不生效，而用户不会知道为什么。
     * <p>
     * 写之前先比一次：内容没变就一个字节都不动。这样「点开配置、什么都没改、点保存」
     * 不会重写文件，也就不会把用户手写的注释洗掉。
     *
     * @param edited 完整的一份配置，不是「只包含改动项」的增量。键表里的项一个都不能少，
     *               空串表示「这一项不要覆盖」。界面里收集上来的那份就是完整的
     */
    public Outcome save(Properties edited) throws IOException {
        Properties local = local();
        Properties next = normalize(edited, local);

        // 现有内容也要按同样的规则规整一遍才比得准：用户那份里可能有值等于默认的冗余项。
        // 这里必须拿 effective()，不能图省事拿 local()——见 normalize 的参数说明，
        // 传一份残缺的配置进去，模板里凡是值非空的项都会被读成「被改成了空」
        Properties current = normalize(effective(), local);
        if (next.equals(current)) {
            return Outcome.UNCHANGED;
        }
        if (next.isEmpty()) {
            // 能走到这里说明文件里既没有覆盖项、也没有本工具不认识的键，删掉不丢任何信息
            Files.deleteIfExists(localFile);
            return Outcome.REMOVED;
        }
        writeAtomically(render(next));
        return Outcome.WRITTEN;
    }

    /**
     * 把一份配置规整成「应该写进覆盖文件的样子」：认得的键里只留与模板不同的，
     * 不认得的键原样保留——用户自己加的，不该被我们悄悄删掉。
     *
     * @param values    要写的值，<b>必须完整</b>（键表里的项一个不少）。缺项会被当成空值，
     *                  于是「模板里本来是 UTF-8、这里没写」就成了「被改成了空」，凭空长出一条覆盖项
     * @param carryOver 不认识的键从哪里搬。<b>必须是现有的本地文件</b>，不能是 {@code values}——
     *                  否则用户手写的其它键会在保存时被无声抹掉
     */
    private Properties normalize(Properties values, Properties carryOver) {
        Properties base = base();
        Properties result = new Properties();

        for (String name : carryOver.stringPropertyNames()) {
            if (!KEYS.contains(name)) {
                result.setProperty(name, carryOver.getProperty(name));
            }
        }

        for (String key : KEYS) {
            String value = text(values, key);
            if (!value.equals(text(base, key))) {
                result.setProperty(key, value);
            }
        }
        return result;
    }

    /**
     * 先写临时文件再改名。
     * 直接写目标文件的话，写到一半崩了会留下一个残缺的 config.properties——
     * 那东西下次启动是要被读的，排起来很烦。同一目录下的改名在 Windows 上也是原子的。
     */
    private void writeAtomically(String text) throws IOException {
        Path temp = localFile.resolveSibling(localFile.getFileName() + ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            try {
                Files.move(temp, localFile,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // 少数文件系统（部分网络盘）不支持原子改名，退化成普通覆盖
                Files.move(temp, localFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 手写文本而不是 Properties.store()：后者会插一行时间戳注释（每次保存文件都不一样），
     * 还会把注释全丢掉。手写才能让这个文件以后直接打开改也看得懂。
     */
    private static String render(Properties values) {
        StringBuilder text = new StringBuilder();
        text.append("# cmd-executor 本地覆盖配置\n")
                .append("#\n")
                .append("# 由界面里的「配置」对话框生成，只记录与内置默认不同的项。\n")
                .append("# 删掉这个文件就完全跟随内置默认（src/main/resources/config.properties）。\n")
                .append("# 路径仍建议用正斜杠 /，理由见内置默认文件开头的说明。\n");

        for (Section section : SECTIONS) {
            List<String> present = new ArrayList<>();
            for (String key : section.keys()) {
                if (values.containsKey(key)) {
                    present.add(key);
                }
            }
            if (present.isEmpty()) {
                continue;
            }
            text.append('\n').append("# ---------- ").append(section.title()).append(" ----------\n");
            appendEntries(text, values, present, false);
        }

        List<String> others = new ArrayList<>();
        for (String name : values.stringPropertyNames()) {
            if (!KEYS.contains(name)) {
                others.add(name);
            }
        }
        if (!others.isEmpty()) {
            Collections.sort(others);
            text.append("\n# ---------- 其它（本工具不认识的键，原样保留） ----------\n");
            appendEntries(text, values, others, true);
        }
        return text.toString();
    }

    private static void appendEntries(StringBuilder text, Properties values, List<String> keys,
                                      boolean foreignKeys) {
        for (String key : keys) {
            text.append(foreignKeys ? escapeKey(key) : key)
                    .append('=')
                    .append(escape(values.getProperty(key)))
                    .append('\n');
        }
    }

    /**
     * 转义。读取端把反斜杠当转义符，所以写出去时必须翻倍，否则
     * {@code C:\Software\yt-dlp} 读回来会变成 {@code C:Softwareyt-dlp}。
     * 反过来，这样写出去的反斜杠路径能原样读回来——模板里那句「必须用正斜杠」
     * 是给手写文件的人看的提醒，不是这里的功能缺陷。
     */
    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * 键的转义，规则比值的严。
     * <p>
     * 只管那些本工具不认识的键——受管键都是我们自己写死的标识符，不会有特殊字符。
     * 但这些外来的键是从文件里解析出来的，往文件里写回去时，名字里的空格、
     * {@code =}、{@code :}、开头的 {@code #} 不转义就会把这一行解析成别的东西。
     */
    private static String escapeKey(String key) {
        StringBuilder out = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean first = i == 0;
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                case '=':
                case ':':
                    out.append('\\').append(c);
                    break;
                case ' ':
                case '#':
                case '!':
                    // 只有出现在开头才有特殊含义：空格会被当成键的分隔，
                    // # 和 ! 会让整行变成注释
                    if (first) {
                        out.append('\\');
                    }
                    out.append(c);
                    break;
                default:
                    out.append(c);
            }
        }
        return out.toString();
    }

    /** 与 Config 读取时的 trim 对齐：存进去什么样，读出来就什么样 */
    private static String text(Properties props, String key) {
        String value = props.getProperty(key);
        return value == null ? "" : value.trim();
    }

    private static List<String> allKeys() {
        List<String> keys = new ArrayList<>();
        for (Section section : SECTIONS) {
            keys.addAll(section.keys());
        }
        return Collections.unmodifiableList(keys);
    }
}
