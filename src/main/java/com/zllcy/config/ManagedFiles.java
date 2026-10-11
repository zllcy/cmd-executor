package com.zllcy.config;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 程序启动目录下的受管文件：可执行文件落在 {@code bin/}，cookies 落在 {@code cookies/}，
 * 都跟根目录分开，不混在一起。
 * <p>
 * 配置键到落地路径只有这一份映射：界面靠它决定哪一行是上传框、复制成什么名字、确认框里说什么。
 *
 * @author zllcy
 */
public final class ManagedFiles {

    /**
     * 一个受管项：相对程序启动目录的路径、提示语里怎么称呼它，以及目录型项要装进去的文件名。
     * 文件名清单非空 ⇔ 目标是目录，一次上传装一整套（ffmpeg 那种：ffmpeg.exe + ffprobe.exe）。
     */
    public static final class Entry {

        private final String path;
        private final String what;
        private final List<String> contents;

        Entry(String path, String what, String... contents) {
            this.path = path;
            this.what = what;
            this.contents = List.of(contents);
        }

        public String path() {
            return path;
        }

        /** 拖进来的那个东西叫什么，用在提示语和 tooltip 里 */
        public String what() {
            return what;
        }

        /** 目录型项要装进去的文件名；单文件项是空的 */
        public List<String> contents() {
            return contents;
        }

        /** 目标是个目录，还是一次只收一个文件 */
        public boolean directory() {
            return !contents.isEmpty();
        }
    }

    private static final Map<String, Entry> ENTRIES = Map.of(
            "ytdlp.cookies.youtube", new Entry("cookies/cookies-youtube.txt", "cookies.txt"),
            "ytdlp.cookies.bilibili", new Entry("cookies/cookies-bilibili.txt", "cookies.txt"),
            "tdl.path", new Entry("bin/tdl.exe", "tdl.exe"),
            "ytdlp.path", new Entry("bin/yt-dlp.exe", "yt-dlp.exe"),
            "ytdlp.deno", new Entry("bin/deno.exe", "deno.exe"),
            // yt-dlp 只用到这两个：ffprobe 合并音视频/嵌封面都要，ffplay 是播放器、不会被调用
            "ytdlp.ffmpeg", new Entry("bin/ffmpeg", "ffmpeg 文件夹", "ffmpeg.exe", "ffprobe.exe"));

    private ManagedFiles() {
    }

    /** 这个配置键受不受管，受管就返回它的落地信息（null = 不受管，界面照旧给输入框） */
    public static Entry of(String key) {
        return ENTRIES.get(key);
    }

    /**
     * 值指向的东西现在在不在（目录型的要清单里的文件都齐，缺一个就等于没装好）。
     * <p>
     * 界面拿它决定这一行的上传框是显示值还是显示成空：空框 = 这块还没传东西，一眼看得出要传哪个。
     * 它只影响显示——配置里那个值原样保留，手动把文件拷进 bin/、cookies/ 之后照样是通的。
     */
    public static boolean present(Entry entry, String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        Path path;
        try {
            path = Paths.get(value);
        } catch (InvalidPathException e) {
            // 路径本身非法，和「不在」对用户是同一件事
            return false;
        }
        if (!entry.directory()) {
            return Files.isRegularFile(path);
        }
        if (!Files.isDirectory(path)) {
            return false;
        }
        for (String name : entry.contents()) {
            if (!Files.isRegularFile(path.resolve(name))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 按受管项的类型装到 target 上（target 是程序启动目录下的相对路径）。界面只走这一条。
     * <p>
     * 分派必须显式写出来：目录型漏掉这一手会落到单文件那支，把一个文件原地写成名叫
     * {@code bin/ffmpeg} 的东西——不报错、也没人查，直到 yt-dlp 合并时才炸。
     */
    public static void install(Entry entry, Path source, Path target) throws IOException {
        if (entry.directory()) {
            installDirectory(source, target, entry.contents());
        } else {
            install(source, target);
        }
    }

    /**
     * 把选中的文件复制到目标上替换旧的。
     * <p>
     * 先落到临时文件再原子改名：Windows 上 {@code Files.copy(REPLACE_EXISTING)} 是「先删旧的、
     * 再拷新的」，拷到一半失败（磁盘满、源在选完之后没了）旧的就已经回不来了。
     */
    public static void install(Path source, Path target) throws IOException {
        // 源是目录时不能放行：Windows 上 Files.copy 会把目标删掉、原地建一个同名空目录，一声不吭，
        // 之后只会看到「文件不存在」
        if (!Files.isRegularFile(source)) {
            throw new IOException("所选路径不是文件：" + source);
        }
        // 挑中的就是目标本身（在文件框里选了程序目录里那份），没什么可拷的
        if (source.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize())) {
            return;
        }

        // bin/ 和 cookies/ 可能还没建过（清干净重跑、或者从以前摊在根目录的老布局升上来）
        Path dir = target.toAbsolutePath().normalize().getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }

        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(temp, target,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // 少数文件系统（部分网络盘）不支持原子改名，退化成普通覆盖
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 目录型的上传：把 {@code required} 里的文件从 source 那边复制到 targetDir 里。
     * <p>
     * 先验证后拷贝——缺文件时一个字节都不动，免得留下装了一半的目录（那个状态 yt-dlp 那边
     * 要到合并时才报错，很难往回追）。
     */
    private static void installDirectory(Path source, Path targetDir, List<String> required)
            throws IOException {
        // 目标被同名文件占着（老版本或手误留下的）：先拦住，不然下面 createDirectories 会报得莫名其妙
        if (Files.exists(targetDir) && !Files.isDirectory(targetDir)) {
            throw new IOException("目标位置被一个同名文件占着，先把它删掉："
                    + targetDir.toAbsolutePath().normalize());
        }
        Path dir = requireDirectoryWith(source, required);
        for (String name : required) {
            try {
                // 每个文件自己走一遍单文件那套（建目录、临时文件、原子改名、源==目标短路都在里面）
                install(dir.resolve(name), targetDir.resolve(name));
            } catch (IOException e) {
                throw new IOException(name + " 没复制成功：" + e.getMessage()
                        + "\n（目标目录可能只更新了一半，重新传一次完整文件夹就行）", e);
            }
        }
    }

    /**
     * 找出要装的那几个文件所在的目录。丢进来的是文件夹就用它，是文件就用它所在目录
     * （单独拖 ffmpeg.exe 进来也很常见）。该目录里凑不齐再看一层子目录——gyan 的解压包
     * 正是 {@code ffmpeg-7.0.2-full_build/bin/} 这个形状。多个候选按名字取第一个，顺序固定，
     * 不看文件系统的脸色。
     */
    private static Path requireDirectoryWith(Path source, List<String> required) throws IOException {
        List<Path> candidates = new ArrayList<>();
        if (Files.isDirectory(source)) {
            candidates.add(source);
        } else if (Files.isRegularFile(source)) {
            Path parent = source.toAbsolutePath().normalize().getParent();
            if (parent == null) {
                throw new IOException("这个路径没有上级目录，认不出文件装在哪：" + source);
            }
            candidates.add(parent);
        } else {
            throw new IOException("选中的路径不是文件也不是文件夹：" + source);
        }
        // 子目录也算候选：解压包外面多套一层是常态。先复制一份再扩，免得边遍历边改
        for (Path candidate : List.copyOf(candidates)) {
            candidates.addAll(subdirectories(candidate));
        }

        Path incomplete = null;
        for (Path candidate : candidates) {
            boolean complete = true;
            for (String name : required) {
                if (!Files.isRegularFile(candidate.resolve(name))) {
                    complete = false;
                    break;
                }
            }
            if (complete) {
                return candidate;
            }
            // 记下第一个「有头一个文件但不全」的目录，好在报错里说清缺什么
            if (incomplete == null && Files.isRegularFile(candidate.resolve(required.get(0)))) {
                incomplete = candidate;
            }
        }

        if (incomplete != null) {
            List<String> missing = new ArrayList<>();
            for (String name : required) {
                if (!Files.isRegularFile(incomplete.resolve(name))) {
                    missing.add(name);
                }
            }
            throw new IOException("这个目录里没有 " + String.join("、", missing) + "：" + incomplete
                    + "\n（yt-dlp 合并音视频要用 ffprobe.exe，它得跟 ffmpeg.exe 放在一起）");
        }
        throw new IOException("没有找到 " + required.get(0) + "：" + source);
    }

    /** 直接子目录，按名字排好序；列不出来就当没有子目录，反正真正找不到文件时会有更贴切的报错 */
    private static List<Path> subdirectories(Path dir) {
        List<Path> found = new ArrayList<>();
        try (Stream<Path> children = Files.list(dir)) {
            children.filter(Files::isDirectory).sorted().forEach(found::add);
        } catch (IOException e) {
            return new ArrayList<>();
        }
        return found;
    }
}
