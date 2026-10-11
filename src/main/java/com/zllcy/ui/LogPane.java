package com.zllcy.ui;

import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;
import java.awt.Font;

/**
 * 日志区。
 * <p>
 * 用 {@link JTextArea} 而不是 JTextPane：不需要富文本，剥掉 ANSI 转义之后纯文本就够，
 * 而 JTextPane 的样式开销在几千行时会很明显。
 *
 * @author zllcy
 * @date 2026-10-11
 */
final class LogPane extends JScrollPane {

    /** 只保留最后这么多行。yt-dlp 一个视频的输出能上万行，不封顶迟早吃光内存 */
    private static final int MAX_LINES = 2000;

    /** ANSI 颜色转义。fatih/color（tdl 用的）在非 TTY 下会自动关色，但别的工具可能发 */
    private static final String ANSI_ESCAPE = "\u001B\\[[;\\d]*[ -/]*[@-~]";

    /** 距离底部多少像素以内算「贴着底」，超过这个阈值就不自动滚动了 */
    private static final int AUTOSCROLL_SLACK = 40;

    private final JTextArea area = new JTextArea();

    LogPane() {
        area.setEditable(false);
        // 行列数决定 pack() 时这块的首选高度。用行列而不是写死像素，
        // 字号随系统 DPI 缩放时会一起变
        area.setRows(14);
        area.setColumns(80);
        // 开了自动换行的话，几千行的文档在窗口缩放时会触发全文重排，拖窗口会明显卡
        area.setLineWrap(false);
        // 必须用逻辑字体 MONOSPACED 而不是写死 "Consolas"：Consolas 没有 CJK 字形，
        // yt-dlp 输出的中文会渲染成方块。逻辑字体会自动做字体回退。
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        setViewportView(area);
    }

    void append(String text) {
        if (text.isEmpty()) {
            return;
        }
        // 必须在插入之前判断：插入之后滚动条已经跟着动了，就分不清用户本来在哪
        boolean stickToBottom = isAtBottom();

        Document document = area.getDocument();
        try {
            document.insertString(document.getLength(), sanitize(text), null);
        } catch (BadLocationException e) {
            return;
        }
        trimToMaxLines(document);

        if (stickToBottom) {
            area.setCaretPosition(document.getLength());
        }
    }

    /** 裸 \r 在 JTextArea 里不是换行，直接删掉；ANSI 转义也一并剥掉 */
    private static String sanitize(String text) {
        return text.replace("\r", "").replaceAll(ANSI_ESCAPE, "");
    }

    /**
     * 从文档头部删除多余的行。
     * 不用 setText 重建：那样会丢掉选区、滚动位置，而且每次全量重排。
     */
    private static void trimToMaxLines(Document document) {
        Element root = document.getDefaultRootElement();
        int excess = root.getElementCount() - MAX_LINES;
        if (excess <= 0) {
            return;
        }
        try {
            document.remove(0, root.getElement(excess).getStartOffset());
        } catch (BadLocationException e) {
            // 删不动就算了，下次继续——不能让日志区把整个界面拖垮
        }
    }

    private boolean isAtBottom() {
        JScrollBar bar = getVerticalScrollBar();
        return bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - AUTOSCROLL_SLACK;
    }
}
