package com.zllcy.ui;

import com.zllcy.config.Config;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 图形界面的入口。命令行入口是 {@link com.zllcy.CmdExecutorApplication}，两者互不影响。
 *
 * @author zllcy
 */
public final class UiApplication {

    private UiApplication() {
    }

    public static void main(String[] args) {
        applySystemLookAndFeel();

        // 配置在 invokeLater 之前加载：Config.load() 失败会抛异常，发生在 EDT 上时
        // 默认异常处理器只打一行堆栈，用户看到的是「双击了没反应」
        Config config;
        try {
            config = Config.load();
        } catch (RuntimeException e) {
            JOptionPane.showMessageDialog(null, "配置加载失败：" + e.getMessage(),
                    "启动失败", JOptionPane.ERROR_MESSAGE);
            return;
        }

        SwingUtilities.invokeLater(() -> {
            DownloadFrame frame = new DownloadFrame(config);
            registerKillHook(frame);
            frame.setVisible(true);
        });
    }

    private static void applySystemLookAndFeel() {
        try {
            // 必须在创建任何 Swing 组件之前调用
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
            // 设不上就用默认外观，不为此中断启动
        }
    }

    /**
     * 安全网：从 IDEA 点 Stop 或控制台 Ctrl+C 时 JVM 直接退出，走不到关窗流程；
     * 没有这个 hook，yt-dlp / ffmpeg 会变成孤儿进程继续跑。
     */
    private static void registerKillHook(DownloadFrame frame) {
        try {
            Runtime.getRuntime().addShutdownHook(
                    new Thread(frame::killChildrenNow, "kill-download-children"));
        } catch (IllegalStateException e) {
            // JVM 已在关闭，加不进去就算了
        }
    }
}
