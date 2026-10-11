package com.zllcy.ui;

import com.zllcy.task.DownloadTask;
import com.zllcy.task.TaskState;

import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

/**
 * 任务列表的表格模型。
 *
 * @author zllcy
 * @date 2026-10-11
 */
public final class TaskTableModel extends AbstractTableModel {

    private static final String[] COLUMNS = {"#", "地址", "工具", "状态", "进度", "说明"};

    /** 进度列的列号，装渲染器和自检时都要用 */
    public static final int COLUMN_PROGRESS = 4;

    private final List<DownloadTask> tasks = new ArrayList<>();

    public void add(DownloadTask task) {
        int row = tasks.size();
        tasks.add(task);
        fireTableRowsInserted(row, row);
    }

    public DownloadTask taskAt(int row) {
        return row >= 0 && row < tasks.size() ? tasks.get(row) : null;
    }

    /** 整体刷新。任务数量是个位数，不值得为「只刷一行」维护行号映射 */
    public void refreshAll() {
        if (!tasks.isEmpty()) {
            fireTableRowsUpdated(0, tasks.size() - 1);
        }
    }

    /** 是否有任务在跑但拿不到百分比（tdl）。界面据此决定要不要持续重绘 */
    public boolean hasRunningWithoutProgress() {
        for (DownloadTask task : tasks) {
            if (task.state() == TaskState.RUNNING && task.progress() < 0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getRowCount() {
        return tasks.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public boolean isCellEditable(int row, int column) {
        // 不返回 false 的话，双击任务行会进入编辑态，把地址改成一个不存在的任务
        return false;
    }

    /**
     * 必须实现：不实现的话所有列都是 Object，进度列拿不到 Double，
     * 也就没法用进度条渲染，将来加排序也会变成按字符串比。
     */
    @Override
    public Class<?> getColumnClass(int column) {
        if (column == 0) {
            return Integer.class;
        }
        return column == COLUMN_PROGRESS ? Double.class : String.class;
    }

    @Override
    public Object getValueAt(int row, int column) {
        DownloadTask task = tasks.get(row);
        switch (column) {
            case 0:
                return task.seq();
            case 1:
                return task.url();
            case 2:
                return task.tool();
            case 3:
                // 用户点了取消、但进程还没死透的这几百毫秒里，给个「取消中…」的反馈
                return task.isCancelRequested() && task.state() == TaskState.RUNNING
                        ? "取消中…" : task.state().label();
            case COLUMN_PROGRESS:
                return task.progress();
            default:
                return task.message();
        }
    }

    /**
     * 进度列的渲染器：画成进度条。
     * <p>
     * 必须拿着 model——光看单元格的值分不清「还没开始」和「正在下但拿不到百分比」，
     * 两者都是负数，但一个该显示空条，另一个该显示跑马灯。
     */
    public static final class ProgressRenderer extends JProgressBar implements TableCellRenderer {

        private final TaskTableModel model;

        public ProgressRenderer(TaskTableModel model) {
            super(0, 100);
            this.model = model;
            setStringPainted(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                                                       boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            DownloadTask task = model.taskAt(row);
            TaskState state = task == null ? null : task.state();
            double fraction = value instanceof Double ? (Double) value : -1;

            if (state == TaskState.SUCCEEDED) {
                // 下完了就是 100%。tdl 全程没有百分比，这里更不能拿它的 -1 去显示跑马灯
                show(1.0);
            } else if (state == TaskState.RUNNING && fraction >= 0) {
                show(fraction);
            } else if (state == TaskState.RUNNING) {
                // 下载器没有进度输出（tdl），跑马灯
                setString("");
                setIndeterminate(true);
            } else {
                // 排队中 / 失败 / 已取消：空条，什么也不显示。
                // 排队中也显示跑马灯的话，看着像已经在下了
                show(-1);
            }
            return this;
        }

        private void show(double fraction) {
            // 顺序不能反：不确定模式下 setValue 会被忽略，
            // 先 setValue 再 setIndeterminate(false) 的话进度条会一直跑马灯，永远不显示百分比
            setIndeterminate(false);
            if (fraction < 0) {
                setValue(0);
                setString("");
            } else {
                setValue((int) Math.round(fraction * 100));
                setString(Math.round(fraction * 100) + "%");
            }
        }
    }
}
