package com.zllcy.config;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * 配置存读的自检。全程在临时目录里跑，一个字节都不会碰项目根下真正的 {@code config.properties}。
 * <p>
 * 重点盖的是「存下去再读回来还是不是原来那个值」——这类 bug 不会当场报错，
 * 而是过几天以「路径怎么不对了」的形式出现，最难查。
 *
 * @author zllcy
 */
public final class ConfigCheck {

    private static int passed;
    private static int failed;

    private ConfigCheck() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("cmd-executor-check");
        try {
            // 每个用例一个独立目录：共用一个文件的话，前一个用例写进去的值会被后一个读到
            checkSchemaCoversTemplate(tempDir(root, "schema"));
            checkRoundTrip(tempDir(root, "roundtrip"));
            checkPathSurvivesIntoConfig(tempDir(root, "path"));
            checkOnlyDiffIsWritten(tempDir(root, "diff"));
            checkUnchangedFileIsNotRewritten(tempDir(root, "unchanged"));
            checkForeignKeysSurvive(tempDir(root, "foreign"));
            checkAllDefaultsRemovesFile(tempDir(root, "defaults"));
            checkBomStripped(tempDir(root, "bom"));
            checkCharsetWarningIsCollected(tempDir(root, "charset-warn"));
            checkCookieWarningGoesToCallback(tempDir(root, "cookies"));
            checkWarningsNeverReachStdout(tempDir(root, "silent"));
        } catch (IllegalStateException e) {
            // 内置模板读不到（资源没拷进输出目录）后面每条都跑不下去，补一条收尾，免得甩一坨堆栈
            System.out.println("  FAIL  后续检查无法继续：" + e.getMessage());
            failed++;
        } finally {
            deleteRecursively(root);
        }

        System.out.println();
        System.out.println("通过 " + passed + " 项，失败 " + failed + " 项");
        if (failed > 0) {
            System.exit(1);
        }
    }

    /**
     * 模板里出现的每个键，界面都得能改到——防的是「往 config.properties 加了一项却忘了加进 KEYS」，
     * 那种情况下这一项在界面上根本不显示，用户既看不到也删不掉。
     */
    private static void checkSchemaCoversTemplate(Path dir) {
        System.out.println("[键表覆盖模板]");
        Properties base;
        try {
            base = store(dir).base();
        } catch (IllegalStateException e) {
            // 构建时资源没拷到输出目录就是这条。说清楚就行，别甩一堆堆栈
            ok("读到了内置模板（" + e.getMessage() + "）", false);
            return;
        }
        ok("模板里的键都被界面认识" + missing(base),
                ConfigStore.KEYS.containsAll(base.keySet()));
        ok("输出模板这一项在键表里", ConfigStore.KEYS.contains("output.template"));
    }

    /** 存下去再读回来，逐键比对。各种会被 Properties 转义规则咬到的值都过一遍 */
    private static void checkRoundTrip(Path dir) throws Exception {
        System.out.println("[存读往返]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        edited.setProperty("proxy.url", "socks5://127.0.0.1:1080");
        edited.setProperty("output.template", "%(title)s [%(id)s] 中文.%(ext)s");
        edited.setProperty("download.dir", "C:/Users/27454/我的 下载/带 空格");
        edited.setProperty("tdl.charset", "GBK");
        store.save(edited);

        Properties readBack = store.effective();
        is("代理地址（含冒号）", readBack.getProperty("proxy.url"), "socks5://127.0.0.1:1080");
        is("文件名模板（含 % [ ] ( ) 和中文）", readBack.getProperty("output.template"),
                "%(title)s [%(id)s] 中文.%(ext)s");
        is("路径里的空格和中文", readBack.getProperty("download.dir"),
                "C:/Users/27454/我的 下载/带 空格");
        is("字符集", readBack.getProperty("tdl.charset"), "GBK");
    }

    /**
     * 反斜杠路径要能一路走到 {@link Config} 的 getter 上。光比 Properties 字面量不够——
     * 模板里专门警告过反斜杠会被吃掉，所以这里走完整的「存盘 → 读回 → 解释成路径」。
     */
    private static void checkPathSurvivesIntoConfig(Path dir) throws Exception {
        System.out.println("[反斜杠路径不被吃掉]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        // 这是用户真的会粘进来的形式（资源管理器里复制路径就是这个样子）
        edited.setProperty("tdl.path", "C:\\Software\\tdl\\tdl.exe");
        store.save(edited);

        Config config = new Config(store.effective());
        is("tdl.path 反斜杠原样保留", config.tdlExe(), Paths.get("C:\\Software\\tdl\\tdl.exe"));
    }

    /**
     * 只写与内置默认不同的项，没动过的项不该出现在覆盖文件里。「只有一项」这条还防着一个很阴的坑：
     * 算「现有内容」时如果拿覆盖文件当完整配置读，缺的键会被当成空串，模板里凡是值非空的项
     * 就都成了「被改成了空」——表现出来就是这里期望 1 却数出 5 行。
     */
    private static void checkOnlyDiffIsWritten(Path dir) throws Exception {
        System.out.println("[只写差异]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        edited.setProperty("proxy.url", "http://127.0.0.1:1080");
        is("返回已写入", store.save(edited), ConfigStore.Outcome.WRITTEN);

        List<String> lines = settingsLines(store.localPath());
        is("覆盖文件里只有一项", lines.size(), 1);
        is("就是改过的那一项", lines.get(0), "proxy.url=http://127.0.0.1:1080");
    }

    /**
     * 内容没变就不该重写文件。用「往文件里塞一行注释，看它还在不在」判定，而不是比 mtime——
     * 重写是确定性的，时间戳的精度不是。
     */
    private static void checkUnchangedFileIsNotRewritten(Path dir) throws Exception {
        System.out.println("[没改动就不重写]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        edited.setProperty("proxy.url", "http://127.0.0.1:1080");
        store.save(edited);

        String handwritten = "# 这行是手写的，重写文件就会没";
        Files.writeString(store.localPath(),
                Files.readString(store.localPath(), StandardCharsets.UTF_8) + handwritten + "\n",
                StandardCharsets.UTF_8);

        ConfigStore second = store(dir);
        Properties same = second.effective();
        is("原样再存一次返回「没有改动」", second.save(same), ConfigStore.Outcome.UNCHANGED);
        ok("手写注释还在（说明真的没重写）",
                Files.readString(store.localPath(), StandardCharsets.UTF_8).contains(handwritten));
    }

    /**
     * 用户手写的、本工具不认识的键不能被悄悄删掉——第一版就丢过：保存时只写受管键，
     * 文件里那行 {@code my.key=...} 随下一次保存人间蒸发。
     */
    private static void checkForeignKeysSurvive(Path dir) throws Exception {
        System.out.println("[不认识的键要留着]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        edited.setProperty("proxy.url", "http://127.0.0.1:1080");
        store.save(edited);

        Files.writeString(store.localPath(),
                Files.readString(store.localPath(), StandardCharsets.UTF_8) + "my.key=hello\n",
                StandardCharsets.UTF_8);

        ConfigStore second = store(dir);
        Properties next = second.effective();
        next.setProperty("tdl.charset", "GBK");
        is("改了别的项之后返回已写入", second.save(next), ConfigStore.Outcome.WRITTEN);
        is("不认识的键还在", second.local().getProperty("my.key"), "hello");
    }

    /** 所有项都等于内置默认时，覆盖文件没有存在意义了 */
    private static void checkAllDefaultsRemovesFile(Path dir) throws Exception {
        System.out.println("[全部等于默认]");
        ConfigStore store = store(dir);

        Properties edited = store.effective();
        edited.setProperty("proxy.url", "http://127.0.0.1:1080");
        store.save(edited);
        ok("先确认文件已经生成", Files.isRegularFile(store.localPath()));

        Properties defaults = store.base();
        is("存一份全默认的 → 文件被删掉", store.save(defaults), ConfigStore.Outcome.REMOVED);
        ok("文件确实没了", !Files.isRegularFile(store.localPath()));

        // 反向：文件里还有不认识的键时不能删，那会连用户的键一起带走
        store.save(defaults);
        Files.writeString(store.localPath(), "my.key=hello\n", StandardCharsets.UTF_8);
        ConfigStore second = store(dir);
        is("有外来键时不能删文件", second.save(second.base()), ConfigStore.Outcome.UNCHANGED);
        ok("文件还在", Files.isRegularFile(second.localPath()));
    }

    /** 记事本存 UTF-8 会带 BOM，不处理的话第一个键就永远匹配不上了 */
    private static void checkBomStripped(Path dir) throws Exception {
        System.out.println("[BOM]");
        Path file = dir.resolve("bom.properties");
        Files.writeString(file, (char) 0xFEFF + "tdl.charset=GBK\n", StandardCharsets.UTF_8);

        ConfigStore store = new ConfigStore(file);
        is("BOM 被剥掉了，键名没被污染", store.local().getProperty("tdl.charset"), "GBK");
    }

    /**
     * 字符集写错时不能当场打印，得攒进 {@link Config#warnings()} 交给加载方——
     * 界面模式下构造 Config 时窗口还没建起来，打到 stdout 用户永远看不到。
     */
    private static void checkCharsetWarningIsCollected(Path dir) throws Exception {
        System.out.println("[字符集写错要攒起来]");
        ConfigStore store = store(dir);
        Properties edited = store.effective();
        edited.setProperty("ytdlp.charset", "NOT-A-CHARSET");
        store.save(edited);

        Config config = new Config(store.effective());
        is("字符集退回默认的 UTF-8", config.ytdlpCharset(), StandardCharsets.UTF_8);
        ok("攒下一条警告，且点明了是哪个键" + config.warnings(),
                config.warnings().size() == 1 && config.warnings().get(0).contains("ytdlp.charset"));
    }

    /**
     * cookies 文件配了却不在时，提示要走调用方给的口子——这个判断是在 worker 线程上下载途中做的。
     * 内置模板里 bilibili 那条本来就指向不存在的文件，所以不能「构造时统一查一遍」。
     */
    private static void checkCookieWarningGoesToCallback(Path dir) throws Exception {
        System.out.println("[cookies 缺失走回调]");
        ConfigStore store = store(dir);
        Path missing = dir.resolve("没有这个文件.txt");

        Properties edited = store.effective();
        edited.setProperty("ytdlp.cookies.youtube", missing.toString());
        store.save(edited);
        Config config = new Config(store.effective());

        List<String> said = new ArrayList<>();
        // 这两个「期望 null」不能走 is()：它拿 expected.equals(actual) 比，期望值传 null 会空指针
        ok("文件不存在时返回 null（不带 cookies 继续下）",
                config.cookieFor("www.youtube.com", said::add) == null);
        ok("说了一句话，且带上具体是哪个文件" + said,
                said.size() == 1 && said.get(0).contains("没有这个文件"));

        // 反方向：没配 cookies 的站点本来就该安安静静，多嘴就成了噪音
        ok("站点没配 cookies 时也返回 null", config.cookieFor("example.com", said::add) == null);
        is("而且一句话都不说", said.size(), 1);

        // 文件真的在：既要用它，也不能吭声
        Path present = dir.resolve("cookies.txt");
        Files.writeString(present, "# netscape\n", StandardCharsets.UTF_8);
        Properties withFile = store.effective();
        withFile.setProperty("ytdlp.cookies.youtube", present.toString());
        store.save(withFile);

        Config second = new Config(store.effective());
        is("文件在就把它拿出来", second.cookieFor("www.youtube.com", said::add),
                present.toAbsolutePath().normalize());
        is("还是不吭声", said.size(), 1);
    }

    /**
     * 这两处提示以前是直接 {@code System.out.println} 的。换掉 stdout 跑一遍，必须一个字都没有。
     * 断言放在恢复 stdout 之后：{@code ok()} 自己也要往控制台打，不恢复的话会被一起收走，
     * 这个用例就既看不见结果、又永远「通过」。
     */
    private static void checkWarningsNeverReachStdout(Path dir) throws Exception {
        System.out.println("[不再往标准输出跑]");
        ConfigStore store = store(dir);
        Properties edited = store.effective();
        edited.setProperty("ytdlp.charset", "NOT-A-CHARSET");
        edited.setProperty("ytdlp.cookies.youtube", dir.resolve("还是没有.txt").toString());
        store.save(edited);

        Config[] holder = new Config[1];
        String printed = captureStdout(() -> {
            holder[0] = new Config(store.effective());
            holder[0].cookieFor("www.youtube.com", line -> { });
        });

        // 先确认警告确实产生了，否则下面那条会因为「本来就什么都没发生」而假绿
        ok("前提：构造 Config 确实攒下了警告", !holder[0].warnings().isEmpty());
        is("构造 + 取 cookies 全程没往标准输出打东西", printed, "");
    }

    // —— 辅助 ——

    /** 换掉 System.out 跑一段，返回期间打出来的东西 */
    private static String captureStdout(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            action.run();
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static Path tempDir(Path root, String name) throws Exception {
        return Files.createDirectories(root.resolve(name));
    }

    private static ConfigStore store(Path dir) {
        return new ConfigStore(dir.resolve("config.properties"));
    }

    private static String missing(Properties base) {
        List<String> missing = new ArrayList<>();
        for (Object key : base.keySet()) {
            if (!ConfigStore.KEYS.contains(key)) {
                missing.add(String.valueOf(key));
            }
        }
        return missing.isEmpty() ? "" : "（漏了 " + String.join(", ", missing) + "）";
    }

    /** 取文件里真正是配置项的那些行，注释和空行不算 */
    private static List<String> settingsLines(Path file) throws Exception {
        List<String> result = new ArrayList<>();
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            for (String line : (Iterable<String>) lines::iterator) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    private static void deleteRecursively(Path dir) throws Exception {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void ok(String what, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  PASS  " + what);
        } else {
            failed++;
            System.out.println("  FAIL  " + what);
        }
    }

    private static void is(String what, Object actual, Object expected) {
        ok(what + "（期望 " + expected + "，实际 " + actual + "）", expected.equals(actual));
    }
}
