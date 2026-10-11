package com.zllcy.process;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从子进程的输出行里解析下载进度。
 * <p>
 * 放在下载器这一层而不是界面里：yt-dlp 的输出格式是「这个下载器的知识」，
 * 界面不该知道它长什么样；tdl 将来要是能输出进度了，也只改 {@link TdlDownloader} 一处。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public interface ProgressParser {

    /** tdl 没有任何机器可读的进度输出，只能显示不确定进度条 */
    ProgressParser NONE = line -> -1;

    /**
     * yt-dlp 加了 {@code --newline} 之后，进度是一行一条，实测形如：
     * <pre>
     * [download]   0.1% of    5.16MiB at  746.36KiB/s ETA 00:07
     * [download] 100% of    5.16MiB in 00:00:03 at 1.56MiB/s
     * [download] Destination: xxx.f137.mp4          ← 不含 %，解析不出来
     * </pre>
     * 只认 {@code [download]} 和 {@code %} 两个锚点，中间的空格数、速度单位怎么变都不受影响。
     */
    ProgressParser YTDLP = new ProgressParser() {

        private final Pattern pattern = Pattern.compile("^\\[download]\\s+([\\d.]+)%");

        @Override
        public double parse(String line) {
            Matcher matcher = pattern.matcher(line);
            if (!matcher.find()) {
                return -1;
            }
            try {
                return Double.parseDouble(matcher.group(1)) / 100.0;
            } catch (NumberFormatException e) {
                // "1.2.3%" 这种畸形输入，当成解析不出来就行，不能让它冒泡上去
                return -1;
            }
        }
    };

    /**
     * @return 0.0 ~ 1.0；解析不出返回 -1，调用方保持原值不动
     */
    double parse(String line);
}
