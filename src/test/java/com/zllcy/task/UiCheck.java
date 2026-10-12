package com.zllcy.task;

import com.zllcy.config.Config;
import com.zllcy.config.ConfigStore;
import com.zllcy.config.ManagedFiles;
import com.zllcy.download.Downloader;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;
import com.zllcy.ui.ConfigDialog;
import com.zllcy.ui.DownloadFrame;
import com.zllcy.ui.TaskTableModel;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import java.awt.Component;
import java.awt.Container;
import java.awt.GridBagLayout;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 界面结构的自检。
 * <p>
 * 放在 {@code com.zllcy.task} 而不是 {@code com.zllcy.ui}：{@link DownloadTask} 的构造函数和状态迁移
 * 都是包内可见的，这个约束不为测试放开。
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
        checkDropTargets();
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

        // 排队中的任务进度字段也是负数，但必须显示成空条——跑马灯看着像已经在下了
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

        // 钉住「先 setIndeterminate(false) 再 setValue」：不确定模式下 setValue 被忽略，写反了会一直跑马灯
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
     * 重试的字段重置：直接在任务上调、不起 worker——起真队列的话，「重试那一刻还是不是排队中」没法断言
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
     * 「添加」之后队列自己就开跑（界面上没有「开始」按钮），「重试」按钮也真的接通了；
     * 重试走的是拒绝路径——那一行还在下载中，点重试应当说清为什么没动它。
     * <p>
     * <b>必须</b>注入假下载器：添加就会启动 worker，拿真工厂会把 yt-dlp 起起来去下 example.com。
     * 假下载器卡在 download() 里不返回，那一行稳稳停在「下载中」，正好用来验证「正在跑」这条路。
     */
    private static void checkRetryButton() throws Exception {
        System.out.println("[添加即开跑与重试按钮]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck-retry");
        AtomicReference<DownloadFrame> holder = new AtomicReference<>();
        BlockingDownloader downloader = new BlockingDownloader();
        try {
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            Throwable buildError = onEdt(() -> holder.set(new DownloadFrame(Config.load(store), store,
                    new DownloaderFactory(List.of(downloader)))));
            ok("构造不抛异常" + (buildError == null ? "" : "：" + buildError), buildError == null);
            if (buildError != null) {
                buildError.printStackTrace();
                return;
            }

            DownloadFrame frame = holder.get();
            JTable table = find(frame, JTable.class).get(0);
            ok("界面上没有「开始」按钮", buttonsNamed(frame, "开始").isEmpty());

            Throwable actionError = onEdt(() -> {
                inputArea(frame).setText("https://example.com/retry-me");
                buttonNamed(frame, "添加").doClick();
            });
            ok("输入 → 添加不抛异常" + (actionError == null ? "" : "：" + actionError),
                    actionError == null);

            // 不点任何按钮，看那一行会不会自己跑起来；worker 在另一个线程上，只能轮询等
            is("添加之后没人再点按钮，那一行自己进了「下载中」",
                    awaitState(table, 0, "下载中"), "下载中");
            is("地址进了表格", table.getModel().getRowCount(), 1);

            Throwable retryError = onEdt(() -> {
                table.setRowSelectionInterval(0, 0);
                buttonNamed(frame, "重试").doClick();
            });
            ok("选中 → 重试不抛异常" + (retryError == null ? "" : "：" + retryError),
                    retryError == null);

            // 空转一个事件，把按钮动作触发的 flush 走完
            onEdt(() -> { });

            is("被拒绝的行没被改动", stateOf(table, 0), "下载中");
            String log = logText(frame);
            ok("日志里报的是加了就开跑" + (log.isEmpty() ? "（日志区是空的）" : ""),
                    log.contains("已加入 1 个地址，开跑"));
            ok("日志里说清了为什么没动" + (log.isEmpty() ? "（日志区是空的）" : ""),
                    log.contains("没有可重试的任务"));
        } finally {
            // 先放行卡着的假下载器：让它自己跑完收尾，别把状态机停在半路
            downloader.release();
            if (holder.get() != null) {
                SwingUtilities.invokeAndWait(holder.get()::dispose);
            }
            deleteRecursively(dir);
        }
    }

    /** 等表格里这一行变成期望的状态，返回最后看到的值（超时就把当时的值报出去） */
    private static String awaitState(JTable table, int row, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        String actual = stateOf(table, row);
        while (!expected.equals(actual) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            actual = stateOf(table, row);
        }
        return actual;
    }

    /** 表格里这一行的状态列（模型只能从 EDT 上读） */
    private static String stateOf(JTable table, int row) throws Exception {
        AtomicReference<Object> state = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> state.set(table.getModel().getValueAt(row, 3)));
        return (String) state.get();
    }

    /** 真正建一次窗口但不显示：抓布局、渲染器装配、字段初始化顺序这类错 */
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
        // 图标来自 target/classes/icon.png（构建时拷的资源）；漏拷或读不动的话这里就是空的，
        // 窗口又退回 Java 默认图标——这条断言同时守着资源拷贝那一步
        ok("窗口图标装上了（" + frame.getIconImages().size() + " 张）",
                !frame.getIconImages().isEmpty());

        SwingUtilities.invokeAndWait(frame::dispose);
    }

    /**
     * 配置通过 {@code setFactory()} 生效：{@link DownloadQueue#add} 在加入那一刻就用工厂解析出工具名，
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

    /** 对话框里 3 个文本框的排列顺序＝ FIELDS 里既不受管也不是 CHARSET 的那几项 */
    private static final String[] TEXT_KEYS = {
            "proxy.url", "download.dir", "output.template",
    };

    /**
     * 6 行受管项：三个可执行文件 + 两份 cookies + ffmpeg 目录，整块都是上传框。
     * ffmpeg 那行的类型放行和多文件手势自检盖不到（真拖拽构造不出来，见 {@link #checkDropTargets}）。
     */
    private static final List<String> MANAGED_KEYS = List.of(
            "tdl.path", "ytdlp.path", "ytdlp.deno",
            "ytdlp.cookies.youtube", "ytdlp.cookies.bilibili", "ytdlp.ffmpeg");

    private static final String PROXY_PROBE = "socks5://自检:1080";
    private static final String TEMPLATE_PROBE = "%(title)s [%(id)s] 自检.%(ext)s";

    /**
     * 对话框既要能打开不炸，也要真的显示出了配置里的值——只数控件个数的话，控件都在但全是空的照样通过。
     * <p>
     * tdl.path 特意配成一个不存在的文件：受管行显示成空，而保存时配置里的值必须原样写回——
     * 「显示规则只影响显示」靠它钉住。其余几行的期望值由 {@link #boxDisplay} 用同一套规则算出来，
     * 本机传没传过都跑得出同样的结论。
     */
    private static void checkConfigDialog() throws Exception {
        System.out.println("[配置对话框]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck");
        try {
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            Properties edited = store.base();
            String missingProgram = dir.resolve("没传过来的.exe").toString();
            edited.setProperty("tdl.path", missingProgram);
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
            // 这里的 owner 是 null（真实运行时才有主窗口），继承指望不上，图标得它自己装
            ok("对话框图标也装上了", !dialog.getIconImages().isEmpty());
            List<JTextField> fields = find(dialog, JTextField.class);
            List<JComboBox> boxes = find(dialog, JComboBox.class);
            is("字段控件齐了（3 个文本框 + 2 个下拉框；6 行受管项是上传框）",
                    fields.size() + boxes.size(), 5);

            ok("文本框显示的就是配置里的值" + shownMismatch(fields, effective),
                    mismatches(fields, effective).isEmpty());

            // 上传框点开的文件框是模态的、自动点不了；这里钉的是「不是输入框、显示着值或提示语、
            // 两个链接按钮在」
            for (String key : MANAGED_KEYS) {
                JComponent box = controlInRowOf(labelFor(dialog, key));
                ok(key + " 行是上传框，不是输入框", !(box instanceof JTextField));
                is("上传框显示的就是配置里的值或提示语（" + key + "）",
                        boxText(box), boxDisplay(key, effective));
                ok("上传框里有「重新选择」和「清除」",
                        buttonsNamed(box, "重新选择").size() == 1
                                && buttonsNamed(box, "清除").size() == 1);
            }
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
            // 走一遍「界面读值 → 存盘 → 再读回」的闭环：控件里显示的确实是能存下去的值
            is("界面里的值原样存进了文件", store.effective().getProperty("proxy.url"), PROXY_PROBE);
            // tdl.path 那行刚才显示成空（目标不在），保存写回去的仍是配置里的原值：
            // 显示规则只影响显示，不是「看不见就当没配」
            is("显示成空的那一行，保存仍写回原值",
                    store.effective().getProperty("tdl.path"), missingProgram);

            // 对话框这时已经 dispose 了，但按钮和监听器还活着、照样能点；恢复默认只动控件、不碰窗口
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
     * 文件落到行里。灌进去的传输只有「粘贴」那种形状：公开的 {@code TransferSupport} 构造器造出来的
     * {@code isDrop()} 恒为 false，真拖放事件离不开原生 peer。文件/目录行上两种形状走同一条路，
     * 所以下面钉的就是真拖放也走的分支。只能人眼的三处：真 OS 拖拽本身、会弹模态框的拒绝路径
     * （一次多个、类型不对），还有受管行的复制——它只认真拖拽，这里能钉的只是「粘贴形状不认」。
     * <p>
     * ffmpeg 那一行的两处放宽（目录型两种形状都收、收到多个文件也照收）同样只能人眼验：都在真拖拽
     * 那条路上，粘贴形状走不到——上面那几条「不认」的断言对它照样成立，不要当成已覆盖。
     */
    private static void checkDropTargets() throws Exception {
        System.out.println("[拖拽接收文件]");
        Path dir = Files.createTempDirectory("cmd-executor-uicheck-drop");
        AtomicReference<ConfigDialog> holder = new AtomicReference<>();
        try {
            ConfigStore store = new ConfigStore(dir.resolve("config.properties"));
            Throwable error = onEdt(() -> holder.set(new ConfigDialog(null, store)));
            ok("构造不抛异常" + (error == null ? "" : "：" + error), error == null);
            if (error != null) {
                error.printStackTrace();
                return;
            }
            ConfigDialog dialog = holder.get();

            Path file = Files.writeString(dir.resolve("送进来的.txt"), "送进来的内容");
            Path folder = Files.createDirectory(dir.resolve("送进来的目录"));

            // 带输入框的路径行只剩下载目录这一行；拿它当代表：送一次文件夹列表，
            // 路径填进输入框（「浏览…」的效果），源目录不挪窝
            JLabel dirLabel = labelFor(dialog, "download.dir");
            JTextField downloadDir = textFieldInRowOf(dirLabel);
            ok("目录行的输入框接了文件列表", acceptsFiles(downloadDir, folder));
            ok("目录送进输入框，认了", receive(downloadDir, fileList(folder.toFile())));
            is("送进来的目录路径填进了输入框", downloadDir.getText(), plainPath(folder));
            ok("源目录没被挪动（只填路径，不搬文件）", Files.isDirectory(folder));

            // 行里每个控件都是同一个接收器：清空后往同行的标签上送，一样填上
            onEdt(() -> downloadDir.setText(""));
            ok("往那一行的标签上送，也认", receive(dirLabel, fileList(folder.toFile())));
            is("从标签上送进来一样填进输入框", downloadDir.getText(), plainPath(folder));

            // 类型不对就拒绝（认不认在 importData 里按种类定，canImport 只看 flavor）。
            // 粘贴形状不弹拒绝框，弹了这里就永远等下去，所以能直接断言
            String beforeRefuse = downloadDir.getText();
            ok("目录行对文件不认，输入框也不动",
                    !receive(downloadDir, fileList(file.toFile()))
                            && beforeRefuse.equals(downloadDir.getText()));

            // 按钮也在行里，接线一个都不能漏
            List<JButton> browses = buttonsNamed(dialog, "浏览…");
            is("只剩下载目录一行有「浏览…」", browses.size(), 1);
            ok("每个「浏览…」都接了文件列表", browses.stream().allMatch(button -> acceptsFiles(button, file)));
            is("「上传…」按钮换成上传框了", buttonsNamed(dialog, "上传…").size(), 0);

            for (String key : MANAGED_KEYS) {
                JLabel label = labelFor(dialog, key);
                JComponent box = controlInRowOf(label);
                ok(key + " 行是上传框，不是输入框", !(box instanceof JTextField));
                ok(key + " 行的标签和上传框都接了文件列表",
                        acceptsFiles(label, file) && acceptsFiles(box, file));
                ok(key + " 行的上传框里有「重新选择」和「清除」",
                        buttonsNamed(box, "重新选择").size() == 1
                                && buttonsNamed(box, "清除").size() == 1);

                // 点「清除」清成空，当闸门的对照组：这一行的复制只认真拖拽，粘贴形状（isDrop=false）
                // 进来必须原封不动，否则剪贴板里有文件时误按 Ctrl+V 就把 bin/ 或 cookies/ 里那份换了。
                // 闸门被拆掉的话这里会先撞上那个确认框——自检是挂住，不是干净地失败
                onEdt(() -> buttonIn(box, "清除").doClick());
                String emptied = boxText(box);
                ok(key + " 行点「清除」后框里回到提示语", emptied != null && emptied.contains("拖到这里"));

                Path target = Paths.get(ManagedFiles.of(key).path());
                // 存在性用 exists 而不是 isRegularFile：ffmpeg 那行的目标是目录
                if (Files.exists(target)) {
                    // 拿这一行自己的目标当送进来的那个：源就是目标时 install 直接返回（目录型逐个文件
                    // 短路），闸门万一破了也不会真写盘，但框里的值会被改成受管路径，断在这儿
                    ok(key + " 行对粘贴形状不认，框里原封不动",
                            !receive(box, fileList(target.toFile())) && emptied.equals(boxText(box)));
                } else {
                    System.out.println("  ----  程序目录里没有 " + target + "，跳过这一行的「粘贴形状不认」");
                }
            }

            // 一次送多个：不认，而且不能弹模态框（弹了这里就永远等下去）
            ok("一次送两个目录不认，输入框也不动",
                    !receive(downloadDir, fileList(folder.toFile(), folder.toFile()))
                            && plainPath(folder).equals(downloadDir.getText()));

            // 文本行不接：送了也没反应
            JTextField proxy = textFieldInRowOf(labelFor(dialog, "proxy.url"));
            String before = proxy.getText();
            ok("普通文本行对文件没反应",
                    !acceptsFiles(proxy, file) && !receive(proxy, fileList(file.toFile()))
                            && before.equals(proxy.getText()));

            // 文本框的 Ctrl+C / Ctrl+V 走同一个处理器，转发写漏了这里就会死。
            // 用本地 Clipboard 验，不碰系统剪贴板；复制到另一个输入框上粘，避开同一控件短路
            JTextField template = textFieldInRowOf(labelFor(dialog, "output.template"));
            onEdt(() -> {
                template.setText("前面选中后面");
                template.setSelectionStart(2);
                template.setSelectionEnd(4);
            });
            Clipboard clipboard = new Clipboard("自检");
            Throwable copyError = onEdt(() -> template.getTransferHandler()
                    .exportToClipboard(template, clipboard, TransferHandler.COPY));
            ok("Ctrl+C 复制不抛异常" + (copyError == null ? "" : "：" + copyError), copyError == null);
            is("剪贴板里正好是选中的那段（说明转发给了文本框原来的处理器）",
                    clipboardText(clipboard), "选中");

            onEdt(() -> downloadDir.setText(""));
            ok("粘进来的字进了输入框（转发给了文本框原来的处理器）",
                    receive(downloadDir, stringFlavor("粘进来的"))
                            && "粘进来的".equals(downloadDir.getText()));
        } finally {
            // 必须 dispose：ConfigDialog 构造里 pack() 过、是可显示窗口，不 dispose 这个 JVM 到点也不会退
            if (holder.get() != null) {
                SwingUtilities.invokeAndWait(holder.get()::dispose);
            }
            deleteRecursively(dir);
        }
    }

    /**
     * 配置里的毛病要真的显示到日志区里，不能只躺在 {@code Config.warnings()} 里。盯的是整条投递链：
     * warnings() → 构造时 post → pending 队列 → EDT 上 flush → 日志区文档，少哪一环都是「配错了没提示」。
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

    /** 在 EDT 上跑一段并把异常收回来：Swing 里抛的东西经常没人接，不主动收就成了静默失败 */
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

    /** 日志区的文本：窗口里那个不可编辑的 JTextArea */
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
            // 不往下拉框内部走：它自带的 JTextField 编辑器和箭头按钮是外观的实现细节，
            // 不是对话框里的字段，数进来数目就错了
            if (child instanceof Container && !(child instanceof JComboBox)) {
                collect((Container) child, type, found);
            }
        }
    }

    private static List<JButton> buttonsNamed(Container root, String text) {
        List<JButton> found = new ArrayList<>();
        for (JButton button : find(root, JButton.class)) {
            if (text.equals(button.getText())) {
                found.add(button);
            }
        }
        return found;
    }

    /** 按配置键找那一行的标签：标签里就印着键名 */
    private static JLabel labelFor(Container dialog, String key) {
        for (JLabel label : find(dialog, JLabel.class)) {
            if (label.getText().contains(">" + key + "<")) {
                return label;
            }
        }
        throw new IllegalStateException("对话框里没找到「" + key + "」那一行");
    }

    /** 标签那一行里 gridx=1 的控件；从标签往下数，撞到下一行标签（gridx 回到 0）就算这行没有 */
    private static JComponent controlInRowOf(JLabel label) {
        Container group = label.getParent();
        GridBagLayout layout = (GridBagLayout) group.getLayout();
        List<Component> children = List.of(group.getComponents());
        for (int i = children.indexOf(label) + 1; i < children.size(); i++) {
            Component next = children.get(i);
            if (layout.getConstraints(next).gridx == 0) {
                break;
            }
            if (next instanceof JComponent && layout.getConstraints(next).gridx == 1) {
                return (JComponent) next;
            }
        }
        throw new IllegalStateException("那一行里没找到输入控件");
    }

    private static JTextField textFieldInRowOf(JLabel label) {
        JComponent control = controlInRowOf(label);
        if (control instanceof JTextField) {
            return (JTextField) control;
        }
        throw new IllegalStateException("那一行的控件不是文本框：" + control.getClass().getName());
    }

    /** 上传框里显示的文字：有值时是值本身，空值是提示语 */
    private static String boxText(JComponent box) {
        List<JLabel> labels = find(box, JLabel.class);
        return labels.isEmpty() ? null : labels.get(0).getText();
    }

    /**
     * 上传框该显示什么：目标在就显示值本身，不在（或值为空）显示提示语；判存在的规则跟界面共用
     * {@link ManagedFiles#present}，本机有没有那些文件都算出同样的结论
     */
    private static String boxDisplay(String key, Properties effective) {
        ManagedFiles.Entry entry = ManagedFiles.of(key);
        String value = effective.getProperty(key, "");
        return ManagedFiles.present(entry, value)
                ? value : "把 " + entry.what() + " 拖到这里，或点击选择";
    }

    /** 这个容器里叫这个名字的第一个按钮 */
    private static JButton buttonIn(Container root, String text) {
        List<JButton> found = buttonsNamed(root, text);
        if (found.isEmpty()) {
            throw new IllegalStateException("里面没找到「" + text + "」按钮");
        }
        return found.get(0);
    }

    /** 把数据送进控件自己的处理器（和「粘贴」同一条路）；返回认不认，抛了算不认并打出堆栈 */
    private static boolean receive(JComponent target, Transferable data) {
        AtomicBoolean accepted = new AtomicBoolean();
        Throwable error = onEdt(() -> accepted.set(target.getTransferHandler()
                .importData(new TransferHandler.TransferSupport(target, data))));
        if (error != null) {
            error.printStackTrace();
            return false;
        }
        return accepted.get();
    }

    /** 这个控件接不接「文件列表」这种拖拽数据 */
    private static boolean acceptsFiles(JComponent target, Path file) {
        TransferHandler handler = target.getTransferHandler();
        return handler != null && handler.canImport(
                new TransferHandler.TransferSupport(target, fileList(file.toFile())));
    }

    /** 界面上填路径的写法：绝对路径 + 正斜杠 */
    private static String plainPath(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }

    /** 手工拼一个只有一种 flavor 的 Transferable（文件和字符串两处共用） */
    private static Transferable single(DataFlavor flavor, Object value) {
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{flavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor asked) {
                return flavor.equals(asked);
            }

            @Override
            public Object getTransferData(DataFlavor asked) throws UnsupportedFlavorException {
                if (!isDataFlavorSupported(asked)) {
                    throw new UnsupportedFlavorException(asked);
                }
                return value;
            }
        };
    }

    /** 文件管理器拖进来时的 flavor */
    private static Transferable fileList(File... files) {
        return single(DataFlavor.javaFileListFlavor, List.of(files));
    }

    /** Ctrl+V 那条路要的字符串 flavor */
    private static Transferable stringFlavor(String text) {
        return single(DataFlavor.stringFlavor, text);
    }

    /** 本地剪贴板里那段字符串，拿不到就是 null */
    private static String clipboardText(Clipboard clipboard) {
        try {
            Transferable data = clipboard.getContents(null);
            return data == null ? null : (String) data.getTransferData(DataFlavor.stringFlavor);
        } catch (UnsupportedFlavorException | IOException e) {
            return null;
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

    /** 卡在 download() 里不返回，让任务停在「下载中」——给「加了就开跑」当靶子；起真下载器会去下 example.com */
    private static final class BlockingDownloader implements Downloader {

        private final CountDownLatch released = new CountDownLatch(1);

        @Override
        public String name() {
            return "自检假下载器";
        }

        @Override
        public boolean supports(String url) {
            return true;
        }

        @Override
        public CommandResult download(String url, CommandListener listener) {
            try {
                // 中断也放行：关窗那条路会打断 worker，别把它永远挂在这儿
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return CommandResult.notLaunched("自检：没有真的下载");
        }

        void release() {
            released.countDown();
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
