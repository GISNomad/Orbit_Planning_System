package com.gisnomad.vgs.task;

import com.gisnomad.vgs.orbital.model.SensorConfig;
import com.gisnomad.vgs.orbital.service.MissionSimService;
import com.gisnomad.vgs.orbital.service.StripCacheService;
import com.gisnomad.vgs.planning.PlanningService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;

/**
 * 长任务服务：仿真 / 条带生成这类分钟级任务异步执行。
 * 提交即返回 taskId，前端轮询进度，完成后一次性取结果（不逐条推送）。
 *
 * <p>当前用内存 ConcurrentHashMap + 线程池；多实例部署时可替换为 Redis + 分布式任务队列，
 * 对前端接口契约不变。
 */
@Service
public class TaskService {
    private static final Logger log = LoggerFactory.getLogger(TaskService.class);

    private final MissionSimService simService;
    private final StripCacheService stripService;
    private final PlanningService planningService;

    /** 任务表 */
    private final ConcurrentHashMap<String, TaskRecord> tasks = new ConcurrentHashMap<>();
    /** requestId -> taskId，短时幂等 */
    private final ConcurrentHashMap<String, String> requestIndex = new ConcurrentHashMap<>();

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2, 4, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(100),
            r -> { Thread t = new Thread(r, "vgs-task"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.CallerRunsPolicy());

    public TaskService(MissionSimService simService, StripCacheService stripService, PlanningService planningService) {
        this.simService = simService;
        this.stripService = stripService;
        this.planningService = planningService;
    }

    /** 提交仿真任务，返回 taskId（幂等） */
    public String submitSimulation(MissionSimService.SimRequest req) {
        String requestId = req.requestId != null && !req.requestId.isBlank()
                ? req.requestId : "";
        if (!requestId.isEmpty()) {
            String existing = requestIndex.get(requestId);
            if (existing != null && !isTerminal(tasks.get(existing))) return existing;
        }
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskRecord rec = new TaskRecord(taskId, TaskRecord.Type.SIMULATION, requestId);
        rec.simRequest = req;
        tasks.put(taskId, rec);
        if (!requestId.isEmpty()) requestIndex.put(requestId, taskId);
        executor.submit(() -> runSimulation(rec, req));
        log.info("提交仿真任务 taskId={}", taskId);
        return taskId;
    }

    /** 提交条带生成任务 */
    public String submitStripGenerate(int daysAhead, String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            String existing = requestIndex.get(requestId);
            if (existing != null && !isTerminal(tasks.get(existing))) return existing;
        }
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskRecord rec = new TaskRecord(taskId, TaskRecord.Type.STRIP_GENERATE, requestId);
        tasks.put(taskId, rec);
        if (requestId != null && !requestId.isBlank()) requestIndex.put(requestId, taskId);
        executor.submit(() -> runStripGenerate(rec, daysAhead));
        log.info("提交条带生成任务 taskId={}", taskId);
        return taskId;
    }

    private void runSimulation(TaskRecord rec, MissionSimService.SimRequest req) {
        rec.status = TaskRecord.Status.RUNNING;
        rec.startedAt = System.currentTimeMillis();
        try {
            rec.message = "轨道计算中…";
            MissionSimService.SimSummary summary = simService.simulate(req, new MissionSimService.ProgressCallback() {
                @Override
                public void onDay(int day, double coveragePercent, int stripeNum) {
                    if (rec.cancelRequested) throw new CancelledException();
                    rec.progress.put("day", day);
                    rec.progress.put("coveredPercent", Math.round(coveragePercent * 100) / 100.0);
                    rec.progress.put("stripeNum", stripeNum);
                    int pct = (int) Math.min(99, Math.round(coveragePercent));
                    rec.progress.put("percent", pct);
                    rec.message = "第 " + day + " 天，已覆盖 " + String.format("%.1f%%", coveragePercent);
                }
            });
            rec.result = summary;
            // 仿真结果默认只留在本次会话；是否进任务库由用户在结果页点「保存为任务」决定
            rec.status = TaskRecord.Status.SUCCEEDED;
            rec.progress.put("percent", 100);
            rec.progress.put("coveredPercent", summary.coveragePercent);
            rec.message = "仿真完成";
        } catch (CancelledException e) {
            rec.status = TaskRecord.Status.CANCELLED;
            rec.message = "已取消";
        } catch (Exception e) {
            rec.status = TaskRecord.Status.FAILED;
            rec.message = "仿真失败：" + e.getMessage();
            log.error("仿真任务 {} 失败", rec.taskId, e);
        } finally {
            rec.finishedAt = System.currentTimeMillis();
        }
    }

    /**
     * 把已完成的仿真结果显式保存为任务。重复调用返回同一个 planId（幂等）。
     */
    public String saveSimResult(String taskId, String name) {
        TaskRecord rec = tasks.get(taskId);
        if (rec == null) throw new IllegalStateException("任务不存在");
        if (rec.status != TaskRecord.Status.SUCCEEDED) throw new IllegalStateException("只有仿真成功的任务才能保存");
        if (!(rec.result instanceof MissionSimService.SimSummary))
            throw new IllegalStateException("任务不是覆盖仿真结果");
        if (!(rec.simRequest instanceof MissionSimService.SimRequest))
            throw new IllegalStateException("仿真提交参数已丢失，无法保存");
        MissionSimService.SimSummary sum = (MissionSimService.SimSummary) rec.result;
        if (sum.planId != null && !sum.planId.isBlank()) return sum.planId;
        String planId = planningService.saveSimulation(
                (MissionSimService.SimRequest) rec.simRequest, sum, name);
        if (planId != null) sum.planId = planId;
        return planId;
    }

    private void runStripGenerate(TaskRecord rec, int daysAhead) {
        rec.status = TaskRecord.Status.RUNNING;
        rec.startedAt = System.currentTimeMillis();
        try {
            rec.message = "条带缓存生成中…";
            rec.progress.put("percent", 10);
            int n = stripService.generate(daysAhead);
            if (n == -1) {
                rec.status = TaskRecord.Status.FAILED;
                rec.message = "已有条带生成在进行中（锁冲突）";
                return;
            }
            Map<String, Object> result = new HashMap<>();
            result.put("inserted", n);
            rec.result = result;
            rec.status = TaskRecord.Status.SUCCEEDED;
            rec.progress.put("percent", 100);
            rec.message = "生成完成，共 " + n + " 条";
        } catch (Exception e) {
            rec.status = TaskRecord.Status.FAILED;
            rec.message = "生成失败：" + e.getMessage();
            log.error("条带生成任务 {} 失败", rec.taskId, e);
        } finally {
            rec.finishedAt = System.currentTimeMillis();
        }
    }

    /** 内部取消信号 */
    private static class CancelledException extends RuntimeException {}

    public TaskRecord get(String taskId) { return tasks.get(taskId); }

    /** 仅 SUCCEEDED 时返回结果 */
    public Object result(String taskId) {
        TaskRecord rec = tasks.get(taskId);
        if (rec == null) return null;
        return rec.status == TaskRecord.Status.SUCCEEDED ? rec.result : null;
    }

    public boolean cancel(String taskId) {
        TaskRecord rec = tasks.get(taskId);
        if (rec == null || isTerminal(rec)) return false;
        rec.cancelRequested = true;
        rec.message = "取消请求已发送";
        return true;
    }

    public List<Map<String, Object>> list(TaskRecord.Type type) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TaskRecord rec : tasks.values()) {
            if (type == null || rec.type == type) out.add(rec.summary());
        }
        out.sort((a, b) -> Long.compare((long) b.get("createdAt"), (long) a.get("createdAt")));
        return out;
    }

    private boolean isTerminal(TaskRecord rec) {
        if (rec == null) return false;
        return rec.status == TaskRecord.Status.SUCCEEDED
                || rec.status == TaskRecord.Status.FAILED
                || rec.status == TaskRecord.Status.CANCELLED;
    }
}
