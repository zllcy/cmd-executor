package com.zllcy.process;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从子进程的输出行里解析下载进度；输出格式属于下载器的知识，所以放在这一层而不是界面里。
 *
 * @author zllcy
 */
public interface ProgressParser {

    /** tdl 没有机器可读的进度输出，界面只能显示不确定进度条 */
    ProgressParser NONE = line -> -1;

    /**
     * 只认 {@code [download]} 和 {@code N%} 两个锚点：空格数、速度单位怎么变都不受影响，
     * {@code [download] Destination: ...} 那种不含 % 的行返回 -1。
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
                // "1.2.3%" 这种畸形输入按解析不出处理，不能让它冒泡
                return -1;
            }
        }
    };

    /** @return 0.0 ~ 1.0；解析不出返回 -1，此时调用方保持原值不动 */
    double parse(String line);
}
