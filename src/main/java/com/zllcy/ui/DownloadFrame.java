package com.zllcy.ui;

import com.zllcy.config.Config;
import com.zllcy.config.ConfigStore;
import com.zllcy.download.DownloaderFactory;
import com.zllcy.download.Urls;
import com.zllcy.task.DownloadQueue;
import com.zllcy.task.DownloadTask;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.TableColumnModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 主窗口：上面粘地址，中间任务列表，下面输出。
 * <p>
 * 全窗口只有一条跨线程主线：<b>后台线程（worker、下载器回调）只往 {@link #pending} 里塞事件，
 * EDT 上由 {@link #flush()} 整批取走</b>。界面组件只在这一步动，别处碰都算错。
 *
 * @author zllcy
 */
public final class DownloadFrame extends JFrame {

    /** 投递到 EDT 的「刷新表格」事件。日志行是 String，两者混在同一个队列里保证顺序 */
    private static final Object ROW_CHANGED = new Object();

    /** 积压到这个数就开始丢日志行，防止后台狂刷时把内存吃光 */
    private static final int MAX_PENDING_EVENTS = 5000;

    private final TaskTableModel model = new TaskTableModel();
    private final JTable table = new JTable(model) {
        @Override
        public String getToolTipText(MouseEvent event) {
            DownloadTask task = model.taskAt(rowAtPoint(event.getPoint()));
            // 失败原因可能很长，列里会被截断，完整内容放悬浮提示
            return task == null || task.message().isEmpty() ? null : task.message();
        }
    };
    private final LogPane logPane = new LogPane();
    private final JTextArea input = new JTextArea(3, 60);
    private final JLabel statusLabel = new JLabel();

    // —— 事件批处理：投递口 ——
    // 攒成一批再唤醒 EDT：否则「每行一次 invokeLater」会把事件队列打爆
    private final BlockingQueue<Object> pending = new LinkedBlockingQueue<>();
    private final AtomicBoolean flushScheduled = new AtomicBoolean();

    private final DownloadQueue.Sink sink = new DownloadQueue.Sink() {
        @Override
        public void log(String line) {
            post(line);
        }

        @Override
        public void rowChanged() {
            post(ROW_CHANGED);
        }
    };

    private final DownloadQueue queue;

    /** 配置的读写都走它。「配置」对话框改的就是它指的那个覆盖文件 */
    private final ConfigStore store;

    /** 构造函数里 pack() 之后要拿它定初始分隔位置 */
    private JSplitPane splitPane;

    /**
     * 跑马灯动画靠组件自身重绘驱动，而它在这里只是渲染器拿的「印章」，不在屏幕上，动画不会自己走。
     * 所以有任务拿不到百分比时，得由外部定时重绘表格把它推起来。
     */
    private final Timer repaintTimer = new Timer(100, e -> {
        if (model.hasRunningWithoutProgress()) {
            table.repaint();
        } else {
            ((Timer) e.getSource()).stop();
        }
    });

    public DownloadFrame(Config config) {
        this(config, ConfigStore.standard());
    }

    /** 自检用这个注入临时路径的 store，免得碰到项目根下真正的 config.properties */
    public DownloadFrame(Config config, ConfigStore store) {
        super("cmd-executor 下载器");
        this.store = store;
        queue = new DownloadQueue(new DownloaderFactory(config), sink);
        reportConfigWarnings(config);

        // 不直接 EXIT_ON_CLOSE：那样 Windows 上没有父死子亡，yt-dlp/ffmpeg 会变成孤儿继续跑。
        // 也不用 DISPOSE_ON_CLOSE：窗口没了但 worker 还活着，JVM 不退出，用户以为关了其实还在偷偷下。
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                exit();
            }
        });

        setLayout(new BorderLayout());
        add(buildInputPanel(), BorderLayout.NORTH);
        add(buildSplitPane(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);

        pack();
        // setResizeWeight 只管后续拖拽的比例，初始分隔位置得显式设。
        // 放到 invokeLater 里是因为此刻窗口还没显示、分隔面板尚未完成布局，直接设不生效
        SwingUtilities.invokeLater(() -> splitPane.setDividerLocation(0.5));
        setMinimumSize(getSize());
        setLocationRelativeTo(null);
    }

    /** 关窗流程和 shutdown hook 共用：同步把正在跑的进程树杀干净 */
    public void killChildrenNow() {
        queue.killRunningNow();
    }

    private JPanel buildInputPanel() {
        input.setLineWrap(true);
        input.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane inputScroll = new JScrollPane(input);
        inputScroll.setBorder(BorderFactory.createTitledBorder("地址（可一次粘多个，按空白或换行分隔）"));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        buttons.add(button("添加", e -> addTasks()));
        buttons.add(button("开始", e -> startQueue()));
        buttons.add(button("取消选中", e -> cancelSelected()));
        buttons.add(button("重试", e -> retrySelected()));
        buttons.add(button("全部取消", e -> cancelAll()));
        buttons.add(button("配置", e -> openConfig()));

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(inputScroll, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    private JSplitPane buildSplitPane() {
        // 默认行高在部分外观下会裁掉中文字形的下缘
        table.setRowHeight(table.getRowHeight() + 6);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.getColumnModel().getColumn(TaskTableModel.COLUMN_PROGRESS)
                .setCellRenderer(new TaskTableModel.ProgressRenderer(model));

        // 列宽按内容给：地址最宽，工具/状态是短词，说明列留给失败原因。
        // AUTO_RESIZE_LAST_COLUMN 让说明列吃掉窗口拉宽多出来的部分，地址列跟着变宽没意义
        TableColumnModel columns = table.getColumnModel();
        columns.getColumn(0).setPreferredWidth(40);
        columns.getColumn(1).setPreferredWidth(460);
        columns.getColumn(2).setPreferredWidth(70);
        columns.getColumn(3).setPreferredWidth(80);
        columns.getColumn(4).setPreferredWidth(150);
        columns.getColumn(5).setPreferredWidth(280);

        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createTitledBorder("任务"));

        JScrollPane logScroll = logPane;
        logScroll.setBorder(BorderFactory.createTitledBorder("输出"));

        splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, logScroll);
        splitPane.setResizeWeight(0.5);
        return splitPane;
    }

    private JPanel buildStatusBar() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        panel.add(statusLabel, BorderLayout.WEST);
        updateStatus();
        return panel;
    }

    private static JButton button(String text, java.awt.event.ActionListener action) {
        JButton button = new JButton(text);
        button.addActionListener(action);
        return button;
    }

    // —— 按钮动作 ——

    private void addTasks() {
        String text = input.getText().trim();
        if (text.isEmpty()) {
            return;
        }

        List<String> urls = new ArrayList<>();
        for (String token : text.split("\\s+")) {
            // 补上协议头。tdl 内部会自己补，yt-dlp 不会——少了这个，粘 "t.me/xxx" 会直接失败。
            // 顺带让表格里显示的就是真正会被下载的地址
            String url = Urls.normalize(token);
            if (!url.isEmpty()) {
                urls.add(url);
            }
        }
        if (urls.isEmpty()) {
            return;
        }

        for (String url : urls) {
            model.add(queue.add(url));
        }
        input.setText("");
        post("已加入 " + urls.size() + " 个地址" + (queue.isStarted() ? "，队列正在运行" : "，点「开始」开跑"));
    }

    private void startQueue() {
        if (queue.isStarted()) {
            post("队列已经在跑了。后加进来的地址会自动接上");
            return;
        }
        queue.start();
        post("队列已启动，按顺序一个一个下");
    }

    private void cancelSelected() {
        int[] rows = table.getSelectedRows();
        if (rows.length == 0) {
            post("先在列表里选中要取消的任务");
            return;
        }
        for (int row : rows) {
            DownloadTask task = model.taskAt(row);
            if (task != null) {
                queue.cancel(task);
            }
        }
    }

    /**
     * 成功和跳过的个数都要报：只报成功的个数的话，选中一个「下载中」的行点下去什么动静都没有，
     * 看着像按钮坏了
     */
    private void retrySelected() {
        int[] rows = table.getSelectedRows();
        if (rows.length == 0) {
            post("先在列表里选中要重试的任务");
            return;
        }
        int retried = 0;
        for (int row : rows) {
            DownloadTask task = model.taskAt(row);
            if (task != null && queue.retry(task)) {
                retried++;
            }
        }
        int skipped = rows.length - retried;
        if (retried == 0) {
            post("没有可重试的任务：只有已失败和已取消的能重试");
            return;
        }
        post("已重新排队 " + retried + " 个任务"
                + (skipped > 0 ? "，跳过 " + skipped + " 个（只有已失败和已取消的能重试）" : "")
                + (queue.isStarted() ? "" : "，点「开始」开跑"));
    }

    private void cancelAll() {
        int count = queue.cancelAll();
        post(count > 0 ? "已取消 " + count + " 个任务" : "没有可取消的任务");
    }

    private void openConfig() {
        ConfigDialog dialog = new ConfigDialog(this, store);
        // 模态，这一行会一直阻塞到对话框关掉
        dialog.setVisible(true);
        if (!dialog.saved()) {
            return;
        }

        Config config;
        try {
            // 特意重新读一遍文件而不是在内存里拼：Config 是不可变的，每处都从文件重新解释一遍，
            // 就不会出现「界面显示的」和「实际生效的」两份状态。走 store 是为了不绕开注入的那个
            config = Config.load(store);
        } catch (RuntimeException e) {
            post("配置已经写进文件了，但重新加载失败：" + e.getMessage());
            return;
        }
        queue.setFactory(new DownloaderFactory(config));
        // 顺序：先报问题再说结论。反过来的话「已生效」和紧跟其后的警告看着像两件事
        // （重新解释一遍配置确实可能带出新的问题，比如刚把字符集手打成了不存在的名字）
        reportConfigWarnings(config);
        post("配置已生效。正在下载的任务不受影响，排在后面的任务会用新配置");
    }

    /**
     * 把 {@link Config#warnings()} 送到日志区。{@code Config} 自己不打印——它不知道前端是谁、
     * 也不知道自己在哪个线程上，由这里代劳。走普通日志那条路，积压过多时同样会被丢。
     */
    private void reportConfigWarnings(Config config) {
        for (String warning : config.warnings()) {
            post(warning);
        }
    }

    private void exit() {
        if (queue.isBusy()) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "还有任务没下完。退出会强制结束它们，确定吗？",
                    "确认退出", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
        }
        queue.shutdownNow();
        dispose();
        System.exit(0);
    }

    // —— 事件批处理：冲刷 ——

    /** 任意线程可调。日志行进队列，状态事件是 {@link #ROW_CHANGED} */
    private void post(Object event) {
        if (event != ROW_CHANGED && pending.size() > MAX_PENDING_EVENTS) {
            // 减压阀：只丢日志，状态刷新一条都不能丢，否则界面会显示成过期状态
            return;
        }
        pending.add(event);
        if (flushScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::flush);
        }
    }

    /** 只在 EDT 上跑 */
    private void flush() {
        // 必须先复位再取：反过来的话，复位之后新入队的事件会看到 flushScheduled 已经是 true，
        // 以为已经有人在排队了，于是不唤醒——那批事件就得等下一条事件来捎带，最坏情况永远不来
        flushScheduled.set(false);

        List<Object> batch = new ArrayList<>();
        pending.drainTo(batch);

        StringBuilder text = new StringBuilder();
        boolean rowChanged = false;
        for (Object event : batch) {
            if (event == ROW_CHANGED) {
                rowChanged = true;
            } else {
                text.append((String) event).append('\n');
            }
        }

        // 先灌文本再刷表格：同一条日志和它引发的状态变化是「原因在前、结果在后」，
        // 表里已经显示「失败」而失败原因还没出现在日志区，是很迷惑的
        if (text.length() > 0) {
            logPane.append(text.toString());
        }
        if (rowChanged) {
            model.refreshAll();
            updateStatus();
            if (!repaintTimer.isRunning()) {
                // 用 isRunning 而不是 restart：进度刷新可能每几十毫秒来一次，
                // restart 会把 100ms 的计时不断推后，跑马灯永远等不到触发
                repaintTimer.start();
            }
        }

        // 补一次：生产者在上面 set(false) 之后、走到这里之前入队，会误判成「已经有 flush 在排队」
        if (!pending.isEmpty() && flushScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::flush);
        }
    }

    private void updateStatus() {
        int queued = 0;
        int running = 0;
        int done = 0;
        int failed = 0;
        int canceled = 0;
        for (int row = 0; row < model.getRowCount(); row++) {
            switch (model.taskAt(row).state()) {
                case QUEUED:
                    queued++;
                    break;
                case RUNNING:
                    running++;
                    break;
                case SUCCEEDED:
                    done++;
                    break;
                case FAILED:
                    failed++;
                    break;
                default:
                    // 兜底的这一支是 CANCELED。五个状态各自在这里露面，
                    // 将来加状态时这一行会当场把新状态算进「已取消」，别删
                    canceled++;
                    break;
            }
        }
        statusLabel.setText("排队 " + queued + " · 下载中 " + running + " · 完成 " + done
                + " · 失败 " + failed + " · 已取消 " + canceled);
    }
}
