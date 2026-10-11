package com.zllcy.ui;

import com.zllcy.config.ConfigStore;
import com.zllcy.config.ManagedFiles;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.TransferHandler;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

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
            new Field("tdl.path", "tdl.exe",
                    "下载 Telegram 链接用的可执行文件；拖进框里或点框选择＝更新 bin/ 下这份", Kind.FILE),
            new Field("ytdlp.path", "yt-dlp.exe",
                    "其它站点都落到它；拖进框里或点框选择＝更新 bin/ 下这份", Kind.FILE),
            new Field("ytdlp.deno", "deno.exe",
                    "下 YouTube 需要。留空 = 不加 --js-runtimes；拖进框里或点框选择＝更新 bin/ 下这份", Kind.FILE),
            new Field("ytdlp.ffmpeg", "ffmpeg 目录",
                    "合并音视频、嵌封面。留空 = 不加 --ffmpeg-location；拖进框里＝更新 bin/ffmpeg/", Kind.DIR),

            new Field("proxy.url", "代理地址", "留空 = 不走代理。例：socks5://localhost:7897", Kind.TEXT),

            new Field("download.dir", "下载目录", "留空 = ~/Downloads/cmd-executor", Kind.DIR),
            new Field("output.template", "文件名模板", "%(title)s 标题、%(id)s 视频 ID、%(ext)s 扩展名", Kind.TEXT),

            new Field("ytdlp.cookies.youtube", "YouTube cookies",
                    "留空或文件不存在 = 不带 cookies；拖进框里或点框选择，会复制到 cookies/ 下", Kind.FILE),
            new Field("ytdlp.cookies.bilibili", "B 站 cookies",
                    "留空或文件不存在 = 不带 cookies；拖进框里或点框选择，会复制到 cookies/ 下", Kind.FILE),

            new Field("ytdlp.charset", "yt-dlp 输出编码", "中文乱码时改成 GBK", Kind.CHARSET),
            new Field("tdl.charset", "tdl 输出编码", "tdl 是 Go 程序，一般保持 UTF-8", Kind.CHARSET),
    };

    private static final String[] CHARSET_CHOICES = {"UTF-8", "GBK", "GB18030"};

    private final ConfigStore store;
    private final Map<String, JTextField> textFields = new HashMap<>();
    private final Map<String, JComboBox<String>> charsetBoxes = new HashMap<>();
    private final Map<String, UploadBox> uploadBoxes = new HashMap<>();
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
                + "相对路径按程序启动目录解析；上传框里的文件不在就显示成空，拖一份进去即可"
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

    /**
     * 一行最多四列：0 标签、1 输入控件（吃掉多余宽度）、2「浏览…」（选路径的行）。
     * 受管行是特例：1-3 整块是一个上传框，没有输入框和按钮
     */
    private void addRow(JPanel group, Field field, Properties effective, boolean overridden) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(2, 4, 2, 4);
        constraints.anchor = GridBagConstraints.WEST;

        constraints.gridx = 0;
        constraints.weightx = 0;
        constraints.fill = GridBagConstraints.NONE;
        JLabel rowLabel = label(field, overridden);
        group.add(rowLabel, constraints);

        constraints.gridx = 1;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        String value = effective.getProperty(field.key, "");
        // 建控件和登记必须挨着写：漏了登记的话 charsetBoxes 是空的，保存和恢复默认都空指针
        JTextField textField = null;
        UploadBox uploadBox = null;
        ManagedFiles.Entry managed = ManagedFiles.of(field.key);
        if (managed != null) {
            constraints.gridwidth = 3;
            uploadBox = new UploadBox(field, managed, value);
            uploadBoxes.put(field.key, uploadBox);
            group.add(uploadBox, constraints);
        } else if (field.kind == Kind.CHARSET) {
            JComboBox<String> box = charsetBox(value);
            charsetBoxes.put(field.key, box);
            group.add(box, constraints);
        } else {
            textField = new JTextField(value, 46);
            textFields.put(field.key, textField);
            group.add(textField, constraints);
        }

        constraints.gridx = 2;
        constraints.weightx = 0;
        constraints.fill = GridBagConstraints.NONE;
        JButton browse = null;
        if (textField != null && (field.kind == Kind.FILE || field.kind == Kind.DIR)) {
            browse = browseButton(field, textField);
            group.add(browse, constraints);
        }

        // 行里每个控件都装着同一个接收器：拖到标签、输入框、按钮还是上传框上，都算「这一行收到一个文件」
        if (field.kind == Kind.FILE || field.kind == Kind.DIR) {
            installDrop(rowLabel, field);
            installDrop(textField, field);
            installDrop(browse, field);
            installDropDeep(uploadBox, field);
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
        setPath(field, chooser.getSelectedFile());
    }

    /** 把路径填进这一行的输入框。统一正斜杠：Windows 两种都认，而配置文件的既定写法是正斜杠 */
    private void setPath(Field field, File file) {
        textFields.get(field.key).setText(file.getAbsolutePath().replace('\\', '/'));
    }

    /** 把值写回界面：受管行是上传框，其余行是输入框 */
    private void setValue(Field field, String value) {
        UploadBox upload = uploadBoxes.get(field.key);
        if (upload != null) {
            upload.setValue(value);
        } else {
            textFields.get(field.key).setText(value);
        }
    }

    /** 点上传框时开文件选择框。选完是复制不是「指路径」，语义和「浏览…」不同，见 {@link #installUpload} */
    private void upload(Field field, ManagedFiles.Entry entry) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("上传 " + field.label);
        // 目录型的项（ffmpeg）选文件夹或选里面的 exe 都行，解析规则两种都认
        chooser.setFileSelectionMode(entry.directory()
                ? JFileChooser.FILES_AND_DIRECTORIES : JFileChooser.FILES_ONLY);
        String current = currentValue(field).trim();
        if (!current.isEmpty()) {
            chooser.setSelectedFile(new File(current));
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        installUpload(field, entry, chooser.getSelectedFile());
    }

    /**
     * 拖放是一步到位的动作，误拖一下就换了手上这份文件，所以先问一句。
     * 「重新选择」那条路不弹：文件框本身就得挑一下，再拦一道只是多一次点击。
     */
    private boolean confirmUpload(Field field, ManagedFiles.Entry entry, File source) {
        Object[] options = {"替换", "取消"};
        // 默认落在「取消」上：这个框就是给误拖兜底的，回车不该直接把手上的文件换掉
        int choice = JOptionPane.showOptionDialog(this,
                uploadAction(entry) + "，替换程序启动目录里现在这份？\n\n来源：" + source,
                "上传 " + field.label, JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE,
                null, options, options[1]);
        return choice == 0;
    }

    /** 确认框正文里「要干什么」那半句：目录型是搬一套文件进去，单文件就是把文件复制成那个路径 */
    private static String uploadAction(ManagedFiles.Entry entry) {
        return entry.directory()
                ? "把里面的 " + String.join("、", entry.contents()) + " 复制到 " + entry.path() + "/"
                : "把文件复制成 " + entry.path();
    }

    /**
     * 把选中的文件复制到程序启动目录下的受管路径（bin/ 或 cookies/），再把路径填进上传框。
     * 点框选择和拖文件进来共用这一条。
     * <p>
     * 文件是当场替换的，点「保存」落盘的只是配置里那个路径，点「取消」也不会把文件换回来。
     * 不弹覆盖确认：要的就是替换，而这份文件随时能再弄一份（cookies 重新导出、exe 重新下载）。
     *
     * @return 成没成（失败已经弹过错误框）
     */
    private boolean installUpload(Field field, ManagedFiles.Entry entry, File source) {
        Path target = Paths.get(entry.path());
        try {
            // 相对路径 = 程序启动目录，和 config.properties 同一个基准。
            // 配置里也存这个相对路径，Config.path() 解析出来的正是刚复制到的那个文件
            // 分派在 install(Entry, …) 里：目录型的项要按清单装一套，走不到单文件那条
            ManagedFiles.install(entry, source.toPath(), target);
        } catch (IOException e) {
            // 目标要写绝对路径：界面上只看得到相对路径，出错时得告诉他那是哪个目录
            JOptionPane.showMessageDialog(this,
                    "复制失败：" + e.getMessage()
                            + "\n\n来源：" + source
                            + "\n目标：" + target.toAbsolutePath().normalize()
                            + "\n（目录不可写、文件正被别的程序占用、磁盘空间不足都会走到这里）",
                    "上传失败", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        setValue(field, entry.path());
        return true;
    }

    /** 给这一行的控件装上拖拽接收器。原来有处理器的（文本框自带一个，管字符串拖放和 Ctrl+C/V）留着转发 */
    private void installDrop(JComponent component, Field field) {
        if (component != null) {
            component.setTransferHandler(new DropHandler(field, component.getTransferHandler()));
        }
    }

    /** 控件和它里面的每一件都装上接收器：鼠标事件只落在最底下那个控件上，不往父容器冒 */
    private void installDropDeep(JComponent component, Field field) {
        if (component == null) {
            return;
        }
        installDrop(component, field);
        for (Component child : component.getComponents()) {
            if (child instanceof JComponent) {
                installDropDeep((JComponent) child, field);
            }
        }
    }

    /**
     * 受管行的上传框，替掉了原来的输入框和按钮：点它或把文件拖进来，走的都是
     * 「复制到程序启动目录下的受管路径」（{@link #installUpload}）。
     * <p>
     * 值是值、显示是显示：<b>目标不在就显示成空的提示语</b>（哪怕配置里写着路径），
     * 这样一眼看得出这一项还缺东西。保存仍写原值，见 {@link #setValue}
     */
    private final class UploadBox extends JPanel {

        private final Field field;
        private final ManagedFiles.Entry entry;
        private final JLabel text = new JLabel();
        private final JPanel actions;
        private final Color normalColor;

        private String value;

        UploadBox(Field field, ManagedFiles.Entry entry, String value) {
            this.field = field;
            this.entry = entry;
            setLayout(new BorderLayout(8, 0));
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createDashedBorder(Color.GRAY),
                    BorderFactory.createEmptyBorder(4, 8, 4, 8)));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            // 「只用得到哪几个文件」放提示语里：它是排版的一部分、会把这一行的标签撑宽，tooltip 不占地方
            setToolTipText("点此选择 " + entry.what() + "，也可以从资源管理器直接拖进来"
                    + (entry.directory() ? "；会装里面的 " + String.join("、", entry.contents())
                    + "（别的文件用不到）" : ""));

            // 框和框里的文字各接一手：鼠标事件不往父容器冒，点着文字时父容器收不到
            MouseAdapter clickToChoose = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    upload(UploadBox.this.field, UploadBox.this.entry);
                }
            };
            addMouseListener(clickToChoose);
            text.addMouseListener(clickToChoose);
            normalColor = text.getForeground();

            actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            actions.setOpaque(false);
            actions.add(linkButton("重新选择", e -> upload(UploadBox.this.field, UploadBox.this.entry)));
            // 清空只是把这一项关掉，程序目录里已复制过去的那份文件不动
            actions.add(linkButton("清除", e -> setValue("")));

            add(text, BorderLayout.CENTER);
            add(actions, BorderLayout.EAST);
            setValue(value);
        }

        String value() {
            return value;
        }

        void setValue(String value) {
            this.value = value;
            // 目标不在就当成空来显示（值本身照旧留着）：空框 = 这块还没传东西，用户才知道要传。
            // 存的是值而不是「显示的结果」——保存写的还是原值，之后手动把文件拷进 bin/ 也一样通
            boolean set = ManagedFiles.present(entry, value);
            text.setText(set ? value : "把 " + entry.what() + " 拖到这里，或点击选择");
            // 提示语才用灰色；有值时得用回标签本来的颜色，灰的像是禁用了
            text.setForeground(set ? normalColor : Color.GRAY);
            actions.setVisible(set);
            revalidate();
        }
    }

    /** 拒绝时弹一句。粘贴不弹：剪贴板里放着一堆文件还按 Ctrl+V 是常事，弹窗只会吓人 */
    private void refuseDrop(TransferHandler.TransferSupport support, String why) {
        if (support.isDrop()) {
            JOptionPane.showMessageDialog(this, why, "拖拽", JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * 接住送进来的文件：受管行＝上传框那套（复制到受管路径），
     * 其余文件/目录行＝「浏览…」那套（只填路径）。数量或类型不对就弹一句话，什么都不改。
     */
    private final class DropHandler extends TransferHandler {

        private final Field field;
        /** 控件原本的处理器：非文件列表的活（粘贴、字符串拖放）原样转给它 */
        private final TransferHandler original;

        DropHandler(Field field, TransferHandler original) {
            this.field = field;
            this.original = original;
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                // 手势是「移动」时原样接受的话，资源管理器在拖完之后会把源文件删掉，所以改收 COPY。
                // 但源没提供 COPY 就不能硬设（setDropAction 对源动作之外的值会抛），粘贴形状也调不得
                if (support.isDrop()
                        && (support.getSourceDropActions() & DnDConstants.ACTION_COPY) != 0) {
                    support.setDropAction(DnDConstants.ACTION_COPY);
                }
                return true;
            }
            return original != null && original.canImport(support);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                return original != null && original.importData(support);
            }
            List<File> files = droppedFiles(support);
            if (files == null || files.isEmpty()) {
                return false;
            }
            ManagedFiles.Entry managed = ManagedFiles.of(field.key);
            // 目录型（ffmpeg）要的是「一套文件」：同时拖 ffmpeg.exe 和 ffprobe.exe 是最自然的手势，
            // 收到几个都用得上——拿第一个当入口，凑不齐会在解析时报错。单文件行仍然只认一个
            if ((managed == null || !managed.directory()) && files.size() != 1) {
                refuseDrop(support, "一次只能拖一个文件（收到 " + files.size() + " 个）");
                return false;
            }
            File file = files.get(0);
            // 目录型两个形状都收（丢文件夹或丢里面的一个 exe），以 entry 为准而不是 Field.kind：
            // 清单里写着要哪些文件的是哪一行，只有它自己知道
            boolean wantsDirectory = field.kind == Kind.DIR;
            if (managed == null && wantsDirectory != file.isDirectory()) {
                refuseDrop(support, "这一行要的是" + (wantsDirectory ? "目录" : "文件")
                        + "，拖进来的是" + (wantsDirectory ? "文件" : "目录") + "：\n" + file);
                return false;
            }
            if (managed != null) {
                // 粘贴（Ctrl+V）和拖放共用 importData 这个入口，而上传是写盘、会顶掉程序目录里那份：
                // 只认真拖拽，剪贴板里放着文件时误按一下不能就把 bin/ 或 cookies/ 里那份换了
                return support.isDrop() && confirmUpload(field, managed, file) && installUpload(field, managed, file);
            }
            // 这条只改界面，粘进来的文件也照填
            setPath(field, file);
            return true;
        }

        /**
         * 文本框上的 Ctrl+C / Ctrl+V 从外观的输入映射进来也落在 TransferHandler 上（绑的就是
         * "copy"/"paste" 两个动作），不把剪贴板这几手转给原来那个，配置框里复制粘贴会全部失灵。
         */
        @Override
        public void exportToClipboard(JComponent comp, Clipboard clip, int action) throws IllegalStateException {
            if (original != null) {
                original.exportToClipboard(comp, clip, action);
            }
        }
    }

    /** 从拖拽数据里取文件列表；取不出来（拖拽源中途没了这类）返回 null，当作没拖过 */
    @SuppressWarnings("unchecked")
    private static List<File> droppedFiles(TransferHandler.TransferSupport support) {
        try {
            return (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
        } catch (UnsupportedFlavorException | IOException e) {
            return null;
        }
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

    /** 链接样式的按钮：不画边框和底色，看着就是一句话，省得框里挤两个方块按钮 */
    private static JButton linkButton(String text, java.awt.event.ActionListener action) {
        JButton button = new JButton(text);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(action);
        return button;
    }

    /** 把各控件填回内置模板的值。等于「清空覆盖」，不是把模板改掉 */
    private void restoreDefaults() {
        for (Field field : FIELDS) {
            String value = base.getProperty(field.key, "");
            // 三类控件分在三个 map 里，取时按同一个 key 挨个试。别按 kind 判断——判错了是空指针
            JComboBox<String> box = charsetBoxes.get(field.key);
            UploadBox upload = uploadBoxes.get(field.key);
            if (box != null) {
                box.setSelectedItem(value);
            } else if (upload != null) {
                upload.setValue(value);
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
        UploadBox upload = uploadBoxes.get(field.key);
        if (upload != null) {
            return upload.value();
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

    /**
     * 只挑「多半是写错了」的项出来，空值一律放过（留空是关掉这一项的正常写法）。
     * <p>
     * 路径类的一项都不查：受管那几行「文件不在就显示成空」，保存时再弹一句「那个路径不存在」
     * 只是把用户已经看到的东西换个地方说一遍，还挡住保存。非受管的路径行（下载目录）不存在
     * 是正常情况——目录会自动建。
     */
    private static List<String> validate(Properties edited) {
        List<String> warnings = new ArrayList<>();
        for (Field field : FIELDS) {
            if (field.kind != Kind.CHARSET) {
                continue;
            }
            String value = edited.getProperty(field.key, "").trim();
            if (value.isEmpty()) {
                continue;
            }
            if (!isSupportedCharset(value)) {
                warnings.add("· " + field.key + " 不是有效的字符集：" + value);
            }
        }
        return warnings;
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
