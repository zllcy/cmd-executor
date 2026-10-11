package com.zllcy.config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
            checkManagedUpload(tempDir(root, "managed-upload"));
            checkFfmpegUpload(tempDir(root, "ffmpeg-upload"));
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

    /**
     * 受管文件的落地规则：按配置键换成固定路径（bin/、cookies/ 下），复制覆盖。复制语义走的是界面上同一个
     * {@link ManagedFiles#install}，只是目标换成临时目录——界面那边目标是启动目录的相对路径，
     * 进程内没法测（那就得往仓库根写文件了）。
     */
    private static void checkManagedUpload(Path dir) throws Exception {
        System.out.println("[受管文件上传]");

        is("YouTube cookies 的落地路径", ManagedFiles.of("ytdlp.cookies.youtube").path(),
                "cookies/cookies-youtube.txt");
        is("B 站 cookies 的落地路径", ManagedFiles.of("ytdlp.cookies.bilibili").path(),
                "cookies/cookies-bilibili.txt");
        is("tdl 的落地路径", ManagedFiles.of("tdl.path").path(), "bin/tdl.exe");
        is("yt-dlp 的落地路径", ManagedFiles.of("ytdlp.path").path(), "bin/yt-dlp.exe");
        is("deno 的落地路径", ManagedFiles.of("ytdlp.deno").path(), "bin/deno.exe");
        is("ffmpeg 的落地路径（仍是个目录，--ffmpeg-location 要的就是目录）",
                ManagedFiles.of("ytdlp.ffmpeg").path(), "bin/ffmpeg");
        // 期望 null 不能走 is()：它拿 expected.equals(actual) 比，期望值传 null 会空指针
        ok("普通配置项不受管（也就是不会长出上传框）", ManagedFiles.of("proxy.url") == null);
        ok("没见过的站点不受管", ManagedFiles.of("ytdlp.cookies.weibo") == null);
        // 相对路径按程序启动目录解析，写进配置后指的就是复制到的那份；两层是布局要求，可执行文件/凭据不摊在根目录
        Path managed = Paths.get(ManagedFiles.of("ytdlp.cookies.youtube").path());
        ok("落地路径是相对路径", !managed.isAbsolute());
        is("落在子目录里", managed.getNameCount(), 2);

        Path source = dir.resolve("www.youtube.com_cookies.txt");
        Path target = dir.resolve("cookies-youtube.txt");
        Files.writeString(source, "first", StandardCharsets.UTF_8);

        ManagedFiles.install(source, target);
        is("复制过去", Files.readString(target, StandardCharsets.UTF_8), "first");
        ok("源文件留在原处（只复制不搬走）", Files.isRegularFile(source));

        Files.writeString(source, "second", StandardCharsets.UTF_8);
        ManagedFiles.install(source, target);
        is("再传一次覆盖旧的", Files.readString(target, StandardCharsets.UTF_8), "second");

        // 挑中的就是目标本身（这里用同一个文件的另一种写法：中间夹一段 ..）。行为契约是不抛、内容原样
        ManagedFiles.install(Paths.get(dir.toString(), "sub", "..", "cookies-youtube.txt"), target);
        is("源就是目标时原样不动", Files.readString(target, StandardCharsets.UTF_8), "second");

        // 目标所在的子目录还不存在（bin/、cookies/ 第一次上传时就是这样）：得自己把目录建出来，
        // 不然真实布局下每次上传都是 NoSuchFileException
        Path nested = dir.resolve("bin").resolve("yt-dlp.exe");
        ManagedFiles.install(source, nested);
        is("目标父目录不存在时自动建出来", Files.readString(nested, StandardCharsets.UTF_8), "second");

        Path bilibili = dir.resolve("cookies-bilibili.txt");
        String missing = ioFailure(() -> ManagedFiles.install(dir.resolve("没有这个文件.txt"), bilibili));
        ok("源文件不存在时抛 IOException（" + missing + "）", missing != null);
        String directory = ioFailure(() -> ManagedFiles.install(dir, bilibili));
        ok("源是目录时抛 IOException（" + directory + "）", directory != null);
        ok("被拒之后没留下目标文件", !Files.exists(bilibili));
    }

    /**
     * 目录型受管项（ffmpeg）：一次要装一套文件，解析规则比单文件多几层——源可以是文件夹、
     * 可以是里面的某个 exe，还可以是套了一层的解压包。这里把这几条路和几条拒绝全过一遍。
     * fixture 都是几十字节的假文件，目标一律落在各自的临时子目录里，不碰真的 exe。
     */
    private static void checkFfmpegUpload(Path dir) throws Exception {
        System.out.println("[ffmpeg 目录型上传]");
        ManagedFiles.Entry entry = ManagedFiles.of("ytdlp.ffmpeg");

        ok("这一项是目录型（清单里写着要装哪些文件）", entry.directory());
        is("清单就是要装的那两个", entry.contents(), List.of("ffmpeg.exe", "ffprobe.exe"));
        ok("单文件项没有清单，走的还是原来那条路", ManagedFiles.of("ytdlp.path").contents().isEmpty());

        Path flat = tempDir(dir, "flat");
        writeFixture(flat.resolve("ffmpeg.exe"), "new-ffmpeg");
        writeFixture(flat.resolve("ffprobe.exe"), "new-ffprobe");
        // 解压包里本来就有这个；留着才能证明「不给它拷」不是句废话
        writeFixture(flat.resolve("ffplay.exe"), "player");

        // present＝「现在就绪了没有」：界面拿它决定这一行的框显示值还是显示成空（只影响显示，
        // 配置里的值原样保存）。单文件项看文件在不在，目录型还要清单里几个都齐
        ManagedFiles.Entry fileEntry = ManagedFiles.of("ytdlp.path");
        ok("空值 = 没就绪", !ManagedFiles.present(fileEntry, ""));
        ok("指着一个不存在的文件 = 没就绪",
                !ManagedFiles.present(fileEntry, dir.resolve("sub-没这个.exe").toString()));
        ok("路径非法也是没就绪（不是崩）", !ManagedFiles.present(fileEntry, "坏\u0000路径"));
        ok("文件在 = 就绪", ManagedFiles.present(fileEntry, flat.resolve("ffmpeg.exe").toString()));

        ok("目录型的：清单齐了才算就绪", ManagedFiles.present(entry, flat.toString()));
        ok("目录型的：指着单个文件不算", !ManagedFiles.present(entry, flat.resolve("ffmpeg.exe").toString()));
        Path halfPresent = tempDir(dir, "present-half");
        writeFixture(halfPresent.resolve("ffmpeg.exe"), "only");
        ok("目录型的：缺一个就没就绪（框会显示成空，提醒重传）",
                !ManagedFiles.present(entry, halfPresent.toString()));

        Path target = dir.resolve("bin").resolve("ffmpeg");
        ManagedFiles.install(entry, flat, target);
        is("平铺目录：ffmpeg.exe 装进去了",
                Files.readString(target.resolve("ffmpeg.exe"), StandardCharsets.UTF_8), "new-ffmpeg");
        is("平铺目录：ffprobe.exe 也装进去了",
                Files.readString(target.resolve("ffprobe.exe"), StandardCharsets.UTF_8), "new-ffprobe");
        ok("ffplay.exe 不拷（yt-dlp 用不到它）", !Files.exists(target.resolve("ffplay.exe")));
        ok("没在目标目录里留下临时文件", !Files.exists(target.resolve("ffmpeg.exe.tmp")));

        writeFixture(flat.resolve("ffmpeg.exe"), "third-ffmpeg");
        writeFixture(flat.resolve("ffprobe.exe"), "third-ffprobe");
        ManagedFiles.install(entry, flat, target);
        is("再传一次：ffmpeg.exe 被覆盖",
                Files.readString(target.resolve("ffmpeg.exe"), StandardCharsets.UTF_8), "third-ffmpeg");
        is("再传一次：ffprobe.exe 也被覆盖（不是只换了头一个）",
                Files.readString(target.resolve("ffprobe.exe"), StandardCharsets.UTF_8), "third-ffprobe");

        // 拖的就是「已经装好的那一份」（框里指着的目录本身）：逐个文件短路，不抛也不动内容
        ManagedFiles.install(entry, target, target);
        is("源就是目标时原样不动",
                Files.readString(target.resolve("ffmpeg.exe"), StandardCharsets.UTF_8), "third-ffmpeg");

        // 解压包套一层：gyan 这份就是 ffmpeg-7.0.2-full_build/bin/ 这个形状。旁边再放一个
        // 只有 ffmpeg.exe 的子目录（名字排在前面），证明挑的是「两个都齐」的那个而不是碰上的第一个
        Path pkg = tempDir(dir, "pkg");
        writeFixture(pkg.resolve("a-half").resolve("ffmpeg.exe"), "half");
        Path innerBin = tempDir(pkg, "bin");
        writeFixture(innerBin.resolve("ffmpeg.exe"), "packed-ffmpeg");
        writeFixture(innerBin.resolve("ffprobe.exe"), "packed-ffprobe");

        Path nested = dir.resolve("nested").resolve("ffmpeg");
        ManagedFiles.install(entry, pkg, nested);
        is("套一层：从子目录里找到了 ffmpeg.exe",
                Files.readString(nested.resolve("ffmpeg.exe"), StandardCharsets.UTF_8), "packed-ffmpeg");
        ok("套一层：ffprobe.exe 也一起装了", Files.isRegularFile(nested.resolve("ffprobe.exe")));

        // 拖的是里面某一个文件：按它所在目录解析（这里用 ffprobe.exe，走「文件 → 上级目录」那条）
        Path perFile = dir.resolve("per-file").resolve("ffmpeg");
        ManagedFiles.install(entry, innerBin.resolve("ffprobe.exe"), perFile);
        ok("拖单个 exe：按它所在目录把两个都装了",
                Files.isRegularFile(perFile.resolve("ffmpeg.exe"))
                        && Files.isRegularFile(perFile.resolve("ffprobe.exe")));

        // 只有 ffmpeg.exe、没有 ffprobe.exe：拒绝，而且一个字节都不动——留下的「装了一半」的目录
        // 平时看不出来，要到 yt-dlp 合并那一步才炸
        Path half = tempDir(dir, "only-ffmpeg");
        writeFixture(half.resolve("ffmpeg.exe"), "alone");
        Path occupiedTarget = dir.resolve("occupied-target").resolve("ffmpeg");
        Files.createDirectories(occupiedTarget);
        writeFixture(occupiedTarget.resolve("ffmpeg.exe"), "old");
        String missingProbe = ioFailure(() -> ManagedFiles.install(entry, half, occupiedTarget));
        ok("缺 ffprobe.exe 时拒绝，并说清缺的是哪个（" + missingProbe + "）",
                missingProbe != null && missingProbe.contains("ffprobe.exe"));
        is("被拒时旧的那份没被动过",
                Files.readString(occupiedTarget.resolve("ffmpeg.exe"), StandardCharsets.UTF_8), "old");
        ok("被拒时也没多出来一个新文件", !Files.exists(occupiedTarget.resolve("ffprobe.exe")));

        Path nowhere = dir.resolve("never-created").resolve("ffmpeg");
        String stillRefused = ioFailure(() -> ManagedFiles.install(entry, half, nowhere));
        ok("目标本来就不存在时，连目录都不给建出来",
                stillRefused != null && !Files.exists(dir.resolve("never-created")));

        Path empty = tempDir(dir, "empty");
        String nothing = ioFailure(() -> ManagedFiles.install(entry, empty, dir.resolve("x").resolve("ffmpeg")));
        ok("连 ffmpeg.exe 都没有时说清找的是什么（" + nothing + "）",
                nothing != null && nothing.contains("ffmpeg.exe"));

        // 目标位置被一个同名文件占着（老布局或者手误留下的）：拦住，别把文件当目录用
        Path occupied = dir.resolve("occupied");
        writeFixture(occupied, "not a directory");
        String taken = ioFailure(() -> ManagedFiles.install(entry, flat, occupied));
        ok("目标被同名文件占着时拒绝（" + taken + "）", taken != null);
        is("那个文件还是原样", Files.readString(occupied, StandardCharsets.UTF_8), "not a directory");

        // 分派入口：单文件项拿到的还是单文件那条路——写的是目标文件本身，不会把 bin/xxx 当目录建
        Path single = dir.resolve("single").resolve("yt-dlp.exe");
        ManagedFiles.install(ManagedFiles.of("ytdlp.path"), flat.resolve("ffplay.exe"), single);
        is("单文件项仍走单文件那条", Files.readString(single, StandardCharsets.UTF_8), "player");
    }

    // —— 辅助 ——

    /** 跑一段会抛 IOException 的动作，抛了返回异常消息，没抛返回 null */
    private interface IoAction {
        void run() throws IOException;
    }

    private static String ioFailure(IoAction action) {
        try {
            action.run();
            return null;
        } catch (IOException e) {
            return e.getMessage();
        }
    }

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

    /** 写个几十字节的假文件当 fixture：自检不碰真的可执行文件 */
    private static void writeFixture(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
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
