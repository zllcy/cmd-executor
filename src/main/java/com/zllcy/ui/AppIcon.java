package com.zllcy.ui;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 窗口图标。图片随程序放在资源里（{@code src/main/resources/icon.png}）。
 * <p>
 * 拆成几个尺寸交给系统挑；只给一张大图的话，小尺寸下由系统自己缩，会很糊。
 *
 * @author zllcy
 */
final class AppIcon {

    /** 资源文件名。没有这个文件就保持 Swing 默认图标，不算错误 */
    private static final String RESOURCE = "/icon.png";

    /** 系统按场景和 DPI 挑，给齐这几种就够了 */
    private static final int[] SIZES = {16, 24, 32, 48, 64, 128, 256};

    private AppIcon() {
    }

    /** 给窗口装图标。资源缺失或读不动时什么都不做 */
    static void applyTo(Window window) {
        List<Image> images = load();
        if (!images.isEmpty()) {
            window.setIconImages(images);
        }
    }

    private static List<Image> load() {
        try (InputStream in = AppIcon.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return List.of();
            }
            BufferedImage source = ImageIO.read(in);
            if (source == null) {
                return List.of();
            }
            return scaleDown(source);
        } catch (IOException e) {
            // 读不动就当没有，不拦着程序启动
            return List.of();
        }
    }

    private static List<Image> scaleDown(BufferedImage source) {
        List<Image> images = new ArrayList<>();
        // 不是方的就不缩：缩到正方形会把图压扁。原图交给系统按需处理
        boolean square = source.getWidth() == source.getHeight();
        if (square) {
            for (int size : SIZES) {
                if (size < source.getWidth()) {
                    images.add(copy(source.getScaledInstance(size, size, Image.SCALE_SMOOTH), size));
                }
            }
        }
        images.add(source);
        return images;
    }

    /**
     * 把缩放结果画进新图：{@code getScaledInstance} 返回惰性图，可能被反复重算；
     * TYPE_INT_ARGB 是为了保住 PNG 的透明底。
     */
    private static BufferedImage copy(Image scaled, int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.drawImage(scaled, 0, 0, null);
        g.dispose();
        return image;
    }
}
