package com.gisnomad.vgs.task;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 长任务记录：仿真/条带生成等分钟级异步任务 */
public class TaskRecord {
    public enum Type { SIMULATION, STRIP_GENERATE }
    public enum Status { PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED }

    public String taskId;
    public Type type;
    public Status status = Status.PENDING;
    public long createdAt = System.currentTimeMillis();
    public long startedAt;
    public long finishedAt;
    public String message = "";
    public String requestId;          // 幂等键

    /** 进度快照：percent / day / coveredPercent / stripeNum 等 */
    public final Map<String, Object> progress = new ConcurrentHashMap<>();

    /** 完成后的结果对象（SimSummary / 条带数字等），不逐条推送 */
    public Object result;

    /** 仿真提交参数：手动保存为任务时用它还原任务区/卫星配置 */
    public Object simRequest;

    /** 协作式取消标志，任务在日循环边界检查 */
    public volatile boolean cancelRequested = false;

    public TaskRecord(String taskId, Type type, String requestId) {
        this.taskId = taskId;
        this.type = type;
        this.requestId = requestId;
        progress.put("percent", 0);
    }

    /** 供列表接口返回的精简视图 */
    public Map<String, Object> summary() {
        Map<String, Object> m = new ConcurrentHashMap<>();
        m.put("taskId", taskId);
        m.put("type", type.name());
        m.put("status", status.name());
        m.put("createdAt", createdAt);
        m.put("finishedAt", finishedAt);
        m.put("message", message);
        m.put("progress", progress);
        return m;
    }
}
