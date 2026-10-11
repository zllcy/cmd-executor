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
 * 下载器的公共骨架：拼出命令 -> 执行 -> 返回结果。
 * <p>
 * 两个下载器真正共用的不是参数拼装（命令长得完全不同），而是这条执行骨架，所以用模板方法固定住。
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

        // 同一个 listener 既收子进程输出、也收拼参数时的提醒，且只建一次：建两个的话
        // 「下载器说的话」和「子进程输出」会走两条路，顺序就不好说了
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
     * 把输出里的进度解析出来转发给调用方。包在这里而不是让界面自己解析：输出格式是下载器的知识。
     * <p>
     * onStarted 必须转发下去——漏了它，界面就拿不到 Process，取消功能会静默失效。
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

    /** 可执行文件路径。没配置时返回 null，由 download 统一报错，不要在这里抛异常 */
    protected abstract Path executable();

    /** 配置项名，路径没配时报错信息里提示用 */
    protected abstract String executableKey();

    /** 工具名，见 {@link Downloader#name()} */
    protected abstract String toolName();

    /**
     * 参数拼装（不含可执行文件本身）。选项在前，URL 放最后。
     *
     * @param warn 拼的过程中有话要跟用户说时用（比如「你配了 cookies 但那个文件不在」）。
     *             只给一个收发字符串的口子，是因为这个阶段也只该说句话，拿不到进度和 Process
     */
    protected abstract List<String> buildArgs(String url, Consumer<String> warn);

    /** 子进程输出的解码字符集 */
    protected abstract Charset charset();

    /** 进度解析方式。默认解析不出来（界面显示不确定进度条），有进度输出的下载器覆写 */
    protected ProgressParser progressParser() {
        return ProgressParser.NONE;
    }

    /** 只有值非空时才把开关和它的值成对加进去，从结构上杜绝 --cookies 缺值那类 bug */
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
