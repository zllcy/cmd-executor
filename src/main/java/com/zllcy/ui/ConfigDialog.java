package com.zllcy.ui;

import com.zllcy.config.ConfigStore;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * 配置对话框。改的是工作目录下的覆盖文件，不动打进 jar 的模板。
 * <p>
 * 显示的是<b>原始值</b>而非解析后的值：{@code download.dir} 留空时界面里就显示空，而不是
 * 解析出来的 {@code ~/Downloads/cmd-executor}——后者一保存就把那个路径钉死了。
 *
 * @author zllcy
 */
public final class ConfigDialog extends JDialog {

    private enum Kind {
        /** 可执行文件或 cookies 文件 */
        FILE,
        /** 目录 */
        DIR,
        /** 普通文本 */
        TEXT,
        /** 字符集名，用下拉框 */
        CHARSET
    }

    /** 一行配置。key 是真正的配置键，label/hint 只用于显示 */
    private static final class Field {

        final String key;
        final String label;
        final String hint;
        final Kind kind;

        Field(String key, String label, String hint, Kind kind) {
            this.key = key;
            this.label = label;
            this.hint = hint;
            this.kind = kind;
        }
    }

    private static final Field[] FIELDS = {
            new Field("tdl.path", "tdl.exe", "下载 Telegram 链接用的可执行文件", Kind.FILE),
            new Field("ytdlp.path", "yt-dlp.exe", "其它站点都落到它", Kind.FILE),
            new Field("ytdlp.deno", "deno.exe", "下 YouTube 需要。留空 = 不加 --js-runtimes", Kind.FILE),
            new Field("ytdlp.ffmpeg", "ffmpeg 目录", "合并音视频、嵌封面。留空 = 不加 --ffmpeg-location", Kind.DIR),

            new Field("proxy.url", "代理地址", "留空 = 不走代理。例：socks5://localhost:7897", Kind.TEXT),

            new Field("download.dir", "下载目录", "留空 = ~/Downloads/cmd-executor", Kind.DIR),
            new Field("output.template", "文件名模板", "%(title)s 标题、%(id)s 视频 ID、%(ext)s 扩展名", Kind.TEXT),

            new Field("ytdlp.cookies.youtube", "YouTube cookies", "留空或文件不存在 = 不带 cookies", Kind.FILE),
            new Field("ytdlp.cookies.bilibili", "B 站 cookies", "留空或文件不存在 = 不带 cookies", Kind.FILE),

            new Field("ytdlp.charset", "yt-dlp 输出编码", "中文乱码时改成 GBK", Kind.CHARSET),
            new Field("tdl.charset", "tdl 输出编码", "tdl 是 Go 程序，一般保持 UTF-8", Kind.CHARSET),
    };

    private static final String[] CHARSET_CHOICES = {"UTF-8", "GBK", "GB18030"};

    /**
     * 只有这几项在文件不存在时才值得提醒。cookies 故意不在此列：缺 cookies 本来就是正常情况
     * （模板里那份 bilibili 的就是明说了不存在的），每次都弹只会把用户训练成闭眼点「是」。
     */
    private static final Set<String> WARN_IF_MISSING = Set.of(
            "tdl.path", "ytdlp.path", "ytdlp.deno", "ytdlp.ffmpeg");

    private final ConfigStore store;
    private final Map<String, JTextField> textFields = new HashMap<>();
    private final Map<String, JComboBox<String>> charsetBoxes = new HashMap<>();
    private final Properties base;

    private boolean saved;

    public ConfigDialog(Window owner, ConfigStore store) {
        super(owner, "配置", ModalityType.APPLICATION_MODAL);
        this.store = store;
        this.base = store.base();

        Properties effective = store.effective();
        Properties local = store.local();

        setLayout(new BorderLayout());
        add(buildHeader(), BorderLayout.NORTH);
        add(buildForm(effective, local), BorderLayout.CENTER);
        add(buildButtons(), BorderLayout.SOUTH);

        pack();
        setMinimumSize(new Dimension(getWidth(), getHeight()));
        setLocationRelativeTo(owner);
    }

    /** 关掉对话框之后调用，判断该不该重新加载配置 */
    public boolean saved() {
        return saved;
    }

    private JLabel buildHeader() {
        JLabel header = new JLabel("<html>保存到：<b>" + escapeHtml(store.localPath().toString())
                + "</b><br><font color='gray' size='-2'>"
                + "只写入与内置默认不同的项；标 * 的是当前已被本地覆盖文件改过的项；"
                + "相对路径按程序启动目录解析"
                + "</font></html>");
        header.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        return header;
    }

    private JPanel buildForm(Properties effective, Properties local) {
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));

        for (ConfigStore.Section section : ConfigStore.SECTIONS) {
            JPanel group = new JPanel(new GridBagLayout());
            group.setBorder(BorderFactory.createTitledBorder(section.title()));
            for (String key : section.keys()) {
                Field field = fieldOf(key);
                if (field != null) {
                    addRow(group, field, effective, local.containsKey(key));
                }
            }
            form.add(group);
            form.add(Box.createVerticalStrut(4));
        }
        return form;
    }

    /** 一行三列：0 标签、1 输入控件（吃掉多余宽度）、2 浏览按钮（只有选路径的行才有） */
    private void addRow(JPanel group, Field field, Properties effective, boolean overridden) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(2, 4, 2, 4);
        constraints.anchor = GridBagConstraints.WEST;

        constraints.gridx = 0;
        constraints.weightx = 0;
        constraints.fill = GridBagConstraints.NONE;
        group.add(label(field, overridden), constraints);

        constraints.gridx = 1;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        String value = effective.getProperty(field.key, "");
        // 建控件和登记必须挨着写：漏了登记的话 charsetBoxes 是空的，保存和恢复默认都空指针
        if (field.kind == Kind.CHARSET) {
            JComboBox<String> box = charsetBox(value);
            charsetBoxes.put(field.key, box);
            group.add(box, constraints);
        } else {
            JTextField text = new JTextField(value, 46);
            textFields.put(field.key, text);
            group.add(text, constraints);
        }

        constraints.gridx = 2;
        constraints.weightx = 0;
        constraints.fill = GridBagConstraints.NONE;
        if (field.kind == Kind.FILE || field.kind == Kind.DIR) {
            JTextField target = textFields.get(field.key);
            group.add(browseButton(field, target), constraints);
        }
    }

    private static JLabel label(Field field, boolean overridden) {
        return new JLabel("<html><b>" + escapeHtml(field.label) + (overridden ? " *" : "")
                + "</b> <font color='gray' size='-2'>" + escapeHtml(field.key) + "</font>"
                + "<br><font color='gray' size='-2'>" + escapeHtml(field.hint) + "</font></html>");
    }

    /**
     * 设成可编辑是为了 UTF-8 / GBK / GB18030 之外的合法字符集也能填——列表只是常见值，不是白名单。
     * <p>
     * 空值<b>不</b>设选中项：那样框里会显示成列表第一项 UTF-8，一保存就把「留空跟随默认」的项钉死。
     */
    private JComboBox<String> charsetBox(String value) {
        JComboBox<String> box = new JComboBox<>(CHARSET_CHOICES);
        box.setEditable(true);
        if (!value.isEmpty()) {
            box.setSelectedItem(value);
        }
        return box;
    }

    private JButton browseButton(Field field, JTextField target) {
        JButton button = new JButton("浏览…");
        button.addActionListener(e -> browse(field, target));
        return button;
    }

    private void browse(Field field, JTextField target) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(field.label);
        chooser.setFileSelectionMode(field.kind == Kind.DIR
                ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);

        String current = target.getText().trim();
        if (!current.isEmpty()) {
            chooser.setSelectedFile(new File(current));
        }

        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        // 统一成正斜杠：Windows 两种都认，而配置文件的既定写法是正斜杠
        target.setText(chooser.getSelectedFile().getAbsolutePath().replace('\\', '/'));
    }

    private JPanel buildButtons() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.add(button("恢复内置默认", e -> restoreDefaults()));

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton save = button("保存", e -> save());
        // 回车即保存。比在输入框上加 KeyListener 可靠：后者在焦点位于「浏览…」上时会失灵
        getRootPane().setDefaultButton(save);
        right.add(save);
        right.add(button("取消", e -> dispose()));

        panel.add(left, BorderLayout.WEST);
        panel.add(right, BorderLayout.EAST);
        return panel;
    }

    private static JButton button(String text, java.awt.event.ActionListener action) {
        JButton button = new JButton(text);
        button.addActionListener(action);
        return button;
    }

    /** 把各控件填回内置模板的值。等于「清空覆盖」，不是把模板改掉 */
    private void restoreDefaults() {
        for (Field field : FIELDS) {
            String value = base.getProperty(field.key, "");
            // 两类控件分在两个 map 里，取时按同一个 key 挨个试。别按 kind 判断——判错了是空指针
            JComboBox<String> box = charsetBoxes.get(field.key);
            if (box != null) {
                box.setSelectedItem(value);
            } else {
                textFields.get(field.key).setText(value);
            }
        }
    }

    /** 从控件读回一份配置。空串是有意义的（表示「关掉这一项」），不要过滤 */
    private Properties collect() {
        Properties edited = new Properties();
        for (Field field : FIELDS) {
            edited.setProperty(field.key, currentValue(field).trim());
        }
        return edited;
    }

    private String currentValue(Field field) {
        JComboBox<String> box = charsetBoxes.get(field.key);
        if (box != null) {
            // 可编辑下拉框的当前文本走 editor，不能只看 getSelectedItem()——手打的没进列表
            Object item = box.getEditor().getItem();
            return item == null ? "" : item.toString();
        }
        return textFields.get(field.key).getText();
    }

    private void save() {
        Properties edited = collect();

        List<String> warnings = validate(edited);
        if (!warnings.isEmpty()) {
            // 只警告不阻断：可能是在给另一台机器配，那些文件以后才出现
            int choice = JOptionPane.showConfirmDialog(this,
                    "下面几项看起来有问题：\n\n" + String.join("\n", warnings) + "\n\n仍要保存吗？",
                    "确认保存", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
        }

        try {
            store.save(edited);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "写入失败：" + e.getMessage(),
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return;
        } catch (IllegalStateException e) {
            // ConfigStore 读模板或读现有覆盖文件失败会抛这个
            JOptionPane.showMessageDialog(this, "配置无效：" + e.getMessage(),
                    "保存失败", JOptionPane.ERROR_MESSAGE);
            return;
        }
        saved = true;
        dispose();
    }

    /** 只挑「多半是写错了」的项出来，空值一律放过（留空是关掉这一项的正常写法） */
    private static List<String> validate(Properties edited) {
        List<String> warnings = new ArrayList<>();
        for (Field field : FIELDS) {
            String value = edited.getProperty(field.key, "").trim();
            if (value.isEmpty()) {
                continue;
            }
            // 路径类的项里只有 WARN_IF_MISSING 那几个值得提醒，理由见那个常量的注释
            if ((field.kind == Kind.FILE || field.kind == Kind.DIR)
                    && !WARN_IF_MISSING.contains(field.key)) {
                continue;
            }
            switch (field.kind) {
                case FILE:
                    if (!exists(value, false)) {
                        warnings.add("· " + field.key + " 指向的文件不存在：" + value);
                    }
                    break;
                case DIR:
                    if (!exists(value, true)) {
                        warnings.add("· " + field.key + " 指向的目录不存在：" + value);
                    }
                    break;
                case CHARSET:
                    if (!isSupportedCharset(value)) {
                        warnings.add("· " + field.key + " 不是有效的字符集：" + value);
                    }
                    break;
                default:
                    break;
            }
        }
        return warnings;
    }

    private static boolean exists(String value, boolean directory) {
        try {
            Path path = Paths.get(value);
            return directory ? Files.isDirectory(path) : Files.isRegularFile(path);
        } catch (InvalidPathException e) {
            // 路径本身非法，和「不存在」对用户是同一件事：这个值用不了
            return false;
        }
    }

    private static boolean isSupportedCharset(String name) {
        try {
            return Charset.isSupported(name);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Field fieldOf(String key) {
        for (Field field : FIELDS) {
            if (field.key.equals(key)) {
                return field;
            }
        }
        return null;
    }

    /** 路径里完全可能出现 & 和 <，不转义的话 JLabel 的 HTML 会解析错 */
    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
