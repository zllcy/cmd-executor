package com.zllcy.download;

import com.zllcy.config.Config;
import com.zllcy.process.CmdExecutorUtil;
import com.zllcy.process.CommandListener;
import com.zllcy.process.CommandResult;
import com.zllcy.process.ProgressParser;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 下载器的公共骨架：拼命令 -> 执行 -> 返回结果。用模板方法固定住这条骨架，
 * 参数拼装由子类各自实现（两个下载器的命令完全不同）。
 *
 * @author zllcy
 */
public abstract class AbstractDownloader implements Downloader {

    protected final Config config;

    protected AbstractDownloader(Config config) {
        this.config = config;
    }

    @Override
    public final CommandResult download(String url, CommandListener listener) {
        Path executable = executable();
        if (executable == null) {
            return CommandResult.notLaunched(
                    "没有配置可执行文件路径，请填写 config.properties 里的 " + executableKey());
        }

        // listener 只包一次：子进程输出和拼参数时的提醒都走它，包两个的话两条路的顺序无法保证
        CommandListener decorated = reportProgress(listener, progressParser());

        List<String> command = new ArrayList<>();
        command.add(executable.toString());
        command.addAll(buildArgs(url, decorated::onOutput));
        return CmdExecutorUtil.execute(command, charset(), decorated);
    }

    @Override
    public final String name() {
        return toolName();
    }

    /**
     * 解析输出里的进度并转发给调用方（输出格式是下载器的知识，界面不解析）。
     * <p>
     * onStarted 必须转发：漏了它界面拿不到 Process，取消会静默失效。
     */
    private static CommandListener reportProgress(CommandListener delegate, ProgressParser parser) {
        return new CommandListener() {

            @Override
            public void onOutput(String line) {
                delegate.onOutput(line);
                double fraction = parser.parse(line);
                if (fraction >= 0) {
                    delegate.onProgress(fraction);
                }
            }

            @Override
            public void onStarted(Process process) {
                delegate.onStarted(process);
            }
        };
    }

    /** 可执行文件路径；没配置返回 null，由 download 统一报错，这里不抛异常 */
    protected abstract Path executable();

    /** 配置项名，没配路径时提示用 */
    protected abstract String executableKey();

    /** 工具名，见 {@link Downloader#name()} */
    protected abstract String toolName();

    /**
     * 参数拼装（不含可执行文件本身），选项在前、URL 放最后。
     *
     * @param warn 有话要跟用户说时用（如「配了 cookies 但文件不在」）；这一步拿不到进度和 Process
     */
    protected abstract List<String> buildArgs(String url, Consumer<String> warn);

    /** 子进程输出的解码字符集 */
    protected abstract Charset charset();

    /** 进度解析方式，默认解析不出来；有进度输出的下载器覆写 */
    protected ProgressParser progressParser() {
        return ProgressParser.NONE;
    }

    /** 值非空时才把开关和值成对加进去，杜绝 --cookies 缺值那类 bug */
    protected static void opt(List<String> args, String flag, String value) {
        if (value != null && !value.isEmpty()) {
            args.add(flag);
            args.add(value);
        }
    }

    protected static void opt(List<String> args, String flag, Path value) {
        opt(args, flag, value == null ? null : value.toString());
    }
}
