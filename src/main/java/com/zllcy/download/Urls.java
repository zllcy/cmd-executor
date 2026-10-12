package com.zllcy.download;

import java.net.URI;
import java.util.Locale;

/**
 * URL 处理：补协议头、取主机名。全是纯函数，方便单独验证。
 *
 * @author zllcy
 */
public final class Urls {

    private Urls() {
    }

    /** "t.me/xxx" -> "https://t.me/xxx"；已经有协议头的原样返回 */
    public static String normalize(String raw) {
        String url = raw == null ? "" : raw.trim();
        return hasScheme(url) ? url : "https://" + url;
    }

    /** 取小写主机名，解析不出来返回 null */
    public static String hostOf(String raw) {
        try {
            String host = URI.create(normalize(raw)).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 不能只查 ":"：那样 "t.me:443/x" 会被误判成带协议头 */
    private static boolean hasScheme(String url) {
        int index = url.indexOf("://");
        return index > 0 && url.substring(0, index).matches("[a-zA-Z][a-zA-Z0-9+.-]*");
    }
}
