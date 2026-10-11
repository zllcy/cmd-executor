package com.zllcy.process;

import java.util.Collections;
import java.util.List;

/**
 * 一次外部命令的执行结果。
 * 用它取代「返回 int 退出码」是为了让失败带上原因，调用方想忽略都难。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class CommandResult {

    private final boolean launched;
    private final int exitCode;
    private final List<String> tail;

    private CommandResult(boolean launched, int exitCode, List<String> tail) {
        this.launched = launched;
        this.exitCode = exitCode;
        this.tail = tail;
    }

    /** 进程正常跑完了（不代表成功，还要看退出码） */
    public static CommandResult launched(int exitCode, List<String> tail) {
        return new CommandResult(true, exitCode, tail);
    }

    /** 进程根本没起来：找不到可执行文件、权限不足、被中断等 */
    public static CommandResult notLaunched(String reason) {
        return new CommandResult(false, -1, Collections.singletonList(reason));
    }

    /** 唯一的成功判据 */
    public boolean ok() {
        return launched && exitCode == 0;
    }

    /** 失败原因：取最后一条非空输出，取不到就退回退出码 */
    public String reason() {
        for (int i = tail.size() - 1; i >= 0; i--) {
            String line = tail.get(i);
            if (line != null && !line.trim().isEmpty()) {
                return line.trim();
            }
        }
        return launched ? "退出码 " + exitCode : "未知原因";
    }

    /** 简短描述，用于拼接失败信息 */
    public String describe() {
        return launched ? "退出码 " + exitCode : "未启动";
    }

    public boolean launched() {
        return launched;
    }

    public int exitCode() {
        return exitCode;
    }

    public List<String> tail() {
        return Collections.unmodifiableList(tail);
    }
}
