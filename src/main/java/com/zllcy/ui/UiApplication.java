package com.zllcy.ui;

import com.zllcy.config.Config;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 图形界面的入口。命令行入口是 {@link com.zllcy.CmdExecutorApplication}，两者互不影响。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class UiApplication {

    private UiApplication() {
    }

    public static void main(String[] args) {
        applySystemLookAndFeel();

        // 在 invokeLater 之前就把配置加载好。Config.load() 失败会抛异常，
        // 要是发生在 EDT 上，默认异常处理器只打一行堆栈，用户看到的是「双击了但什么都没发生」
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
            // 设不上就用默认外观，不值得为它中断启动
        }
    }

    /**
     * 安全网：从 IDEA 点红色 Stop，或者在控制台 Ctrl+C，JVM 会直接退出，走不到关窗流程。
     * 没有这个 hook 的话 yt-dlp / ffmpeg 会变成孤儿进程继续跑。
     */
    private static void registerKillHook(DownloadFrame frame) {
        try {
            Runtime.getRuntime().addShutdownHook(
                    new Thread(frame::killChildrenNow, "kill-download-children"));
        } catch (IllegalStateException e) {
            // JVM 已经在关闭了，加不进去就算了
        }
    }
}
