package com.zllcy;

/**
 * @author zllcy
 * @date 2024-05-29 19:22
 */
public interface Downloader {

    /**
     * 这个下载器能不能处理该 URL。
     * 路由知识放在各自策略里，新增站点只需要加一个类再注册一行。
     */
    boolean supports(String url);

    /**
     * 下载。不再 throws Exception —— 失败会带上原因放进 CommandResult，
     * 避免调用方写一句 catch (Exception) 就把原因丢掉。
     */
    CommandResult download(String url);
}
