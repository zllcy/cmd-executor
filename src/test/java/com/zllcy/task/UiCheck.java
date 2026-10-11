package com.zllcy.task;

import com.zllcy.config.Config;
import com.zllcy.config.ConfigStore;
import com.zllcy.download.Downloader;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;
import com.zllcy.ui.ConfigDialog;
import com.zllcy.ui.DownloadFrame;
import com.zllcy.ui.TaskTableModel;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 界面结构的自检。
 * <p>
 * 放在 {@code com.zllcy.task} 而不是 {@code com.zllcy.ui}：{@link DownloadTask} 的构造函数和状态迁移
 * 都是包内可见的——只有 {@link DownloadQueue} 能建任务、驱动状态机，这个约束不为测试放开。
 * <p>
 * 刻意<b>不</b>调 {@code setVisible(true)}：验的是组件装配和模型取数，窗口观感只能靠人眼看。
 *
 * @author zllcy
 */
public final class UiCheck {

    private static int passed;
    private static int failed;

    private UiCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkTableModel();
        checkProgressRenderer();
        checkFactorySwap();
        checkConfigDialog();
        checkConfigWarningsReachLog();
        checkMarkQueuedResets();
        checkRetryButton();
        checkFrameBuilds();

        System.out.println();
        System.out.println("通过 " + passed + " 项，失败 " + failed + " 项");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void checkTableModel() {
        System.out.println("[任务表格模型]");
        TaskTableModel model = new TaskTableModel();
        DownloadTask task = new DownloadTask(1, "https://example.com/a", "yt-dlp");
        model.add(task);

        is("列数", model.getColumnCount(), 6);
        is("列名 0", model.getColumnName(0), "#");
        is("列名 4", model.getColumnName(4), "进度");
        is("列名 5", model.getColumnName(5), "说明");

        // 进度列必须是 Double：返回 Object 的话 JTable 找不到进度条渲染器
        is("进度列类型", model.getColumnClass(TaskTableModel.COLUMN_PROGRESS), Double.class);
        is("# 列类型", model.getColumnClass(0), Integer.class);
        ok("单元格不可编辑", !model.isCellEditable(0, 1));

        is("初始状态", model.getValueAt(0, 3), "排队中");
        near("初始进度为负（表示未知）", (Double) model.getValueAt(0, 4), -1);

        task.setProgress(0.453);
        near("进度取数", (Double) model.getValueAt(0, 4), 0.453);

        ok("排队中的任务不需要重绘", !model.hasRunningWithoutProgress());

        DownloadTask running = new DownloadTask(2, "https://t.me/x", "tdl");
        running.markRunning();
        model.add(running);
        ok("运行中且拿不到百分比 → 需要重绘", model.hasRunningWithoutProgress());
        is("运行中显示「下载中」", model.getValueAt(1, 3), "下载中");

        running.requestCancel();
        is("点了取消但进程还没死透时显示「取消中…」", model.getValueAt(1, 3), "取消中…");

        running.setProgress(0.5);
        ok("有进度后不再需要重绘", !model.hasRunningWithoutProgress());

        DownloadTask canceled = new DownloadTask(3, "https://t.me/y", "tdl");
        canceled.markRunning();
        canceled.markCanceled();
        model.add(canceled);
        ok("已取消的任务不需要重绘", !model.hasRunningWithoutProgress());
    }

    private static void checkProgressRenderer() {
        System.out.println("[进度条渲染器]");
        TaskTableModel model = new TaskTableModel();
        TaskTableModel.ProgressRenderer renderer = new TaskTableModel.ProgressRenderer(model);

        // 排队中的任务进度字段也是负数，但它必须显示成空条——
        // 显示跑马灯的话看着像已经在下了
        model.add(new DownloadTask(1, "https://example.com/q", "yt-dlp"));
        JProgressBar bar = render(renderer, -1.0, 0);
        ok("排队中显示空条而不是跑马灯",
                !bar.isIndeterminate() && bar.getValue() == 0 && bar.getString().isEmpty());

        DownloadTask running = new DownloadTask(2, "https://t.me/x", "tdl");
        running.markRunning();
        model.add(running);
        bar = render(renderer, -1.0, 1);
        ok("运行中且拿不到百分比 → 跑马灯", bar.isIndeterminate());
        is("跑马灯不显示文字", bar.getString(), "");

        bar = render(renderer, 0.453, 1);
        ok("运行中且拿得到百分比 → 确定模式", !bar.isIndeterminate());
        is("进度条数值", bar.getValue(), 45);
        is("进度条文字", bar.getString(), "45%");

        // 关键顺序：不确定模式下 setValue 会被忽略。这条断言就是钉住
        // 「必须先 setIndeterminate(false) 再 setValue」，写反了进度条会一直跑马灯
        render(renderer, -1.0, 1);
        bar = render(renderer, 0.8, 1);
        ok("从不确定切回确定模式后数值生效", !bar.isIndeterminate() && bar.getValue() == 80);

        DownloadTask done = new DownloadTask(3, "https://t.me/y", "tdl");
        done.markRunning();
        done.markSucceeded();
        model.add(done);
        bar = render(renderer, -1.0, 2);
        ok("已完成但全程没有百分比（tdl）→ 显示 100% 而不是跑马灯",
                !bar.isIndeterminate() && bar.getValue() == 100);

        DownloadTask failed = new DownloadTask(4, "https://example.com/f", "yt-dlp");
        failed.markRunning();
        failed.markFailed("boom");
        model.add(failed);
        bar = render(renderer, -1.0, 3);
        ok("失败显示空条", !bar.isIndeterminate() && bar.getValue() == 0);
    }

    private static JProgressBar render(TaskTableModel.ProgressRenderer renderer,
                                       double value, int row) {
        return (JProgressBar) renderer.getTableCellRendererComponent(
                null, value, false, false, row, TaskTableModel.COLUMN_PROGRESS);
    }

    /**
     * 重试的字段重置：一次钉死整份契约。直接在任务上调，不起 worker，零抖动——
     * 起真队列去验这个的话，「重试那一刻还是不是排队中」根本没法断言
     */
    private static void checkMarkQueuedResets() {
        System.out.println("[重试回到排队中]");
        TaskTableModel model = new TaskTableModel();
        DownloadTask task = new DownloadTask(1, "https://example.com/f", "yt-dlp");
        model.add(task);

        task.markRunning();
        task.requestCancel();
        task.setProgress(0.453);
        is("前提：跑着点了取消，显示为「取消中…」", model.getValueAt(0, 3), "取消中…");
        task.markFailed("找不到可执行文件");
        is("前提：已失败", task.state(), TaskState.FAILED);

        task.markQueued();
        is("状态列回到「排队中」而不是「取消中…」", model.getValueAt(0, 3), "排队中");
        near("进度回到未知（否则进度条停在上一次的位置）", (Double) model.getValueAt(0, 4), -1);
        is("说明列清空（否则排队中的行还挂着上次的失败原因）", model.getValueAt(0, 5), "");
        ok("取消标记被清掉", !task.isCancelRequested());
    }

    /**
     * 「重试」按钮真的接通了。走的是拒绝路径：刚添加进来的行还在排队中，点重试应当说清为什么没动它。
     * 全程不点「开始」，所以不会起 worker、不会真的下载。
     */
    private static void checkRetryButton() throws Exception {
        System.out.println("[重试按钮]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck-retry");
        try {
            // 用临时 store：点「添加」会走到真的下载器工厂，但只问 supports()，不碰可执行文件
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            AtomicReference<DownloadFrame> holder = new AtomicReference<>();
            Throwable buildError = onEdt(() -> holder.set(new DownloadFrame(Config.load(store), store)));
            ok("构造不抛异常" + (buildError == null ? "" : "：" + buildError), buildError == null);
            if (buildError != null) {
                buildError.printStackTrace();
                return;
            }

            DownloadFrame frame = holder.get();
            JTable table = find(frame, JTable.class).get(0);
            Throwable actionError = onEdt(() -> {
                inputArea(frame).setText("https://example.com/retry-me");
                buttonNamed(frame, "添加").doClick();
                table.setRowSelectionInterval(0, 0);
                buttonNamed(frame, "重试").doClick();
            });
            ok("输入 → 添加 → 选中 → 重试这一串不抛异常"
                    + (actionError == null ? "" : "：" + actionError), actionError == null);

            // 空转一个事件，把按钮动作触发的 flush 走完
            onEdt(() -> { });

            is("地址进了表格", table.getModel().getRowCount(), 1);
            is("被拒绝的行没被改动", table.getModel().getValueAt(0, 3), "排队中");
            String log = logText(frame);
            ok("日志里说清了为什么没动" + (log.isEmpty() ? "（日志区是空的）" : ""),
                    log.contains("没有可重试的任务"));

            onEdt(frame::dispose);
        } finally {
            deleteRecursively(dir);
        }
    }

    /** 真正建一次窗口，但不显示。能抓住布局、渲染器装配、字段初始化顺序这类错 */
    private static void checkFrameBuilds() throws Exception {
        System.out.println("[窗口装配]");
        Config config = Config.load();

        AtomicReference<DownloadFrame> holder = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                holder.set(new DownloadFrame(config));
            } catch (Throwable t) {
                error.set(t);
            }
        });

        ok("DownloadFrame 构造不抛异常" + (error.get() == null ? "" : "：" + error.get()),
                error.get() == null);
        if (error.get() != null) {
            error.get().printStackTrace();
            return;
        }

        DownloadFrame frame = holder.get();
        is("标题", frame.getTitle(), "cmd-executor 下载器");
        ok("关窗交给确认逻辑处理，而不是直接退出",
                frame.getDefaultCloseOperation() == JFrame.DO_NOTHING_ON_CLOSE);

        SwingUtilities.invokeAndWait(frame::dispose);
    }

    /**
     * 配置通过 {@code setFactory()} 生效。{@link DownloadQueue#add} 在加入那一刻就用工厂解析出工具名，
     * 所以这里不起 worker、纯同步就能验「换完之后加进来的任务认的是新工厂」。
     */
    private static void checkFactorySwap() {
        System.out.println("[改完配置换工厂]");
        DownloadQueue queue = new DownloadQueue(factory("旧工具"), SINK);
        DownloadTask earlier = queue.add("https://example.com/a");
        is("换之前加的任务记的是旧工具", earlier.tool(), "旧工具");

        queue.setFactory(factory("新工具"));
        is("换之后加的任务用新工具", queue.add("https://example.com/b").tool(), "新工具");
        is("已经加进来的任务不被追溯改动", earlier.tool(), "旧工具");
    }

    /** 对话框里 9 个文本框的排列顺序，就是 FIELDS 里非 CHARSET 那几项的顺序 */
    private static final String[] TEXT_KEYS = {
            "tdl.path", "ytdlp.path", "ytdlp.deno", "ytdlp.ffmpeg",
            "proxy.url", "download.dir", "output.template",
            "ytdlp.cookies.youtube", "ytdlp.cookies.bilibili",
    };

    private static final String PROXY_PROBE = "socks5://自检:1080";
    private static final String TEMPLATE_PROBE = "%(title)s [%(id)s] 自检.%(ext)s";

    /**
     * 对话框既要能打开不炸，也要真的显示出了配置里的值——只数控件个数的话，控件都在但全是空的照样通过。
     * <p>
     * 只清空 4 个外部工具路径：它们指向本机可能不存在的文件，非空时校验会弹模态确认框，
     * 自检就卡在 EDT 上等人点「是」。其余项留着原值，正是要验显示得对不对。
     */
    private static void checkConfigDialog() throws Exception {
        System.out.println("[配置对话框]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck");
        try {
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            Properties edited = store.base();
            for (String key : List.of("tdl.path", "ytdlp.path", "ytdlp.deno", "ytdlp.ffmpeg")) {
                edited.setProperty(key, "");
            }
            edited.setProperty("proxy.url", PROXY_PROBE);
            edited.setProperty("output.template", TEMPLATE_PROBE);
            store.save(edited);
            Properties effective = store.effective();

            AtomicReference<ConfigDialog> holder = new AtomicReference<>();
            AtomicReference<Throwable> error = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    holder.set(new ConfigDialog(null, store));
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            ok("构造不抛异常" + (error.get() == null ? "" : "：" + error.get()), error.get() == null);
            if (error.get() != null) {
                error.get().printStackTrace();
                return;
            }

            ConfigDialog dialog = holder.get();
            List<JTextField> fields = find(dialog, JTextField.class);
            List<JComboBox> boxes = find(dialog, JComboBox.class);
            is("字段控件齐了（9 个文本框 + 2 个下拉框）", fields.size() + boxes.size(), 11);

            ok("文本框显示的就是配置里的值" + shownMismatch(fields, effective),
                    mismatches(fields, effective).isEmpty());
            ok("字符集下拉框显示的是配置里的值",
                    boxes.size() == 2
                            && "UTF-8".equals(effective.getProperty("ytdlp.charset"))
                            && "UTF-8".equals(editorText(boxes.get(0)))
                            && "UTF-8".equals(editorText(boxes.get(1))));

            AtomicReference<Throwable> saveError = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    buttonNamed(dialog, "保存").doClick();
                } catch (Throwable t) {
                    saveError.set(t);
                }
            });
            ok("点「保存」不抛异常（这里曾因下拉框没登记而空指针）"
                            + (saveError.get() == null ? "" : "：" + saveError.get()),
                    saveError.get() == null);
            ok("保存后回报已保存", dialog.saved());
            // 走一趟「界面读值 → 存盘 → 再读回」的闭环：控件里显示的确实是能存下去的值
            is("界面里的值原样存进了文件", store.effective().getProperty("proxy.url"), PROXY_PROBE);

            // 另一个空指针点是它。对话框这时已经 dispose 了，但按钮和监听器还活着，
            // 照样能点——恢复默认只动控件，不碰窗口
            AtomicReference<Throwable> restoreError = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    buttonNamed(dialog, "恢复内置默认").doClick();
                } catch (Throwable t) {
                    restoreError.set(t);
                }
            });
            ok("点「恢复内置默认」不抛异常"
                            + (restoreError.get() == null ? "" : "：" + restoreError.get()),
                    restoreError.get() == null);
        } finally {
            deleteRecursively(dir);
        }
    }

    /**
     * 配置里的毛病要真的显示到日志区里，不能只躺在 {@code Config.warnings()} 里。盯的是整条投递链：
     * warnings() → 构造时 post → pending 队列 → EDT 上 flush → 日志区文档，少哪一环都是「配错了但没提示」。
     */
    private static void checkConfigWarningsReachLog() throws Exception {
        System.out.println("[配置警告进日志区]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck-warn");
        try {
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            Properties edited = store.base();
            edited.setProperty("ytdlp.charset", "NOT-A-CHARSET");
            store.save(edited);

            Config config = Config.load(store);
            ok("前提：Config 确实攒下了警告" + config.warnings(), !config.warnings().isEmpty());

            AtomicReference<DownloadFrame> holder = new AtomicReference<>();
            AtomicReference<Throwable> error = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    // 构造期就会 post，所以这一段跑完，冲刷还排在 EDT 队列里没执行
                    holder.set(new DownloadFrame(config, store));
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            ok("构造不抛异常" + (error.get() == null ? "" : "：" + error.get()), error.get() == null);
            if (error.get() != null) {
                error.get().printStackTrace();
                return;
            }

            // 空转一个事件，把排在后面的那次 flush 走完（invokeAndWait 按队列顺序执行）
            SwingUtilities.invokeAndWait(() -> { });

            String log = logText(holder.get());
            ok("日志区里出现了这条警告" + (log.isEmpty() ? "（日志区是空的）" : "") ,
                    log.contains("ytdlp.charset"));

            SwingUtilities.invokeAndWait(holder.get()::dispose);
        } finally {
            deleteRecursively(dir);
        }
    }

    /** 在 EDT 上跑一段并把异常收回来。Swing 里抛出来的东西经常没人接，不主动收就成了静默失败 */
    private static Throwable onEdt(Runnable action) {
        AtomicReference<Throwable> error = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    action.run();
                } catch (Throwable t) {
                    error.set(t);
                }
            });
        } catch (Exception e) {
            error.set(e);
        }
        return error.get();
    }

    /** 粘地址的输入框：窗口里唯一可编辑的那个 JTextArea */
    private static JTextArea inputArea(DownloadFrame frame) {
        for (JTextArea area : find(frame, JTextArea.class)) {
            if (area.isEditable()) {
                return area;
            }
        }
        throw new IllegalStateException("窗口里没找到可编辑的输入框");
    }

    /** 日志区的文本。窗口里那个不可编辑的 JTextArea 就是它，可编辑的是粘地址的输入框 */
    private static String logText(DownloadFrame frame) {
        for (JTextArea area : find(frame, JTextArea.class)) {
            if (!area.isEditable()) {
                return area.getText();
            }
        }
        return "";
    }

    /** 字段值和配置不一致的那些键，一致则为空列表 */
    private static List<String> mismatches(List<JTextField> fields, Properties effective) {
        List<String> bad = new ArrayList<>();
        for (int i = 0; i < TEXT_KEYS.length && i < fields.size(); i++) {
            String expected = effective.getProperty(TEXT_KEYS[i], "");
            if (!expected.equals(fields.get(i).getText())) {
                bad.add(TEXT_KEYS[i] + "：期望「" + expected + "」实际「" + fields.get(i).getText() + "」");
            }
        }
        if (fields.size() != TEXT_KEYS.length) {
            bad.add("文本框个数：期望 " + TEXT_KEYS.length + "，实际 " + fields.size());
        }
        return bad;
    }

    private static String shownMismatch(List<JTextField> fields, Properties effective) {
        List<String> bad = mismatches(fields, effective);
        return bad.isEmpty() ? "" : "：" + String.join("；", bad);
    }

    /** 可编辑下拉框当前的文本，得走 editor —— getSelectedItem() 拿不到手打进去的 */
    private static Object editorText(JComboBox box) {
        return box.getEditor().getItem();
    }

    private static <T> List<T> find(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(root, type, found);
        return found;
    }

    private static <T> void collect(Container root, Class<T> type, List<T> found) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            // 不往下拉框内部走：它自带一个 JTextField 编辑器和一个箭头按钮，
            // 都是外观的实现细节，不是对话框里的字段，数进来数目就错了
            if (child instanceof Container && !(child instanceof JComboBox)) {
                collect((Container) child, type, found);
            }
        }
    }

    private static JButton buttonNamed(Container root, String text) {
        for (JButton button : find(root, JButton.class)) {
            if (text.equals(button.getText())) {
                return button;
            }
        }
        throw new IllegalStateException("对话框里没找到「" + text + "」按钮");
    }

    private static void deleteRecursively(Path dir) throws Exception {
        try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
            for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static DownloaderFactory factory(String toolName) {
        return new DownloaderFactory(List.of(new StubDownloader(toolName)));
    }

    /** 只用来验工具名。真下载不会走到它，所以 download() 直接抛 */
    private static final class StubDownloader implements Downloader {

        private final String toolName;

        StubDownloader(String toolName) {
            this.toolName = toolName;
        }

        @Override
        public String name() {
            return toolName;
        }

        @Override
        public boolean supports(String url) {
            return true;
        }

        @Override
        public CommandResult download(String url, CommandListener listener) {
            throw new UnsupportedOperationException("自检不真的下载");
        }
    }

    private static final DownloadQueue.Sink SINK = new DownloadQueue.Sink() {
        @Override
        public void log(String line) {
        }

        @Override
        public void rowChanged() {
        }
    };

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

    private static void near(String what, double actual, double expected) {
        ok(what + "（期望 " + expected + "，实际 " + actual + "）",
                Math.abs(actual - expected) < 0.001);
    }
}
