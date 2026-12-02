package com.gisnomad.vgs.task;

import com.gisnomad.vgs.common.ApiResponse;
import com.gisnomad.vgs.orbital.service.MissionSimService;
import com.gisnomad.vgs.orbital.service.StripCacheService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 长任务统一接口：提交 / 进度 / 结果 / 取消 / 列表。
 * 前端轮询只更新进度条，SUCCEEDED 后一次取完整结果。
 */
@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskService taskService;
    private final StripCacheService stripService;

    public TaskController(TaskService taskService, StripCacheService stripService) {
        this.taskService = taskService;
        this.stripService = stripService;
    }

    /** 提交覆盖仿真任务 */
    @PostMapping("/simulation")
    public ApiResponse<Map<String, Object>> submitSimulation(@RequestBody MissionSimService.SimRequest req) {
        if (req.missionWkt == null || req.missionWkt.isBlank())
            return ApiResponse.fail(400, "missionWkt 不能为空");
        if (req.satellites == null || req.satellites.isEmpty())
            return ApiResponse.fail(400, "satellites 不能为空");
        if (req.startMillis <= 0) req.startMillis = System.currentTimeMillis();
        String taskId = taskService.submitSimulation(req);
        return ApiResponse.ok(Map.of("taskId", taskId));
    }

    /** 提交条带生成任务（手动触发一次） */
    @PostMapping("/strip/generate")
    public ApiResponse<Map<String, Object>> submitStrip(
            @RequestParam(defaultValue = "6") int daysAhead,
            @RequestParam(required = false) String requestId) {
        String taskId = taskService.submitStripGenerate(daysAhead, requestId);
        return ApiResponse.ok(Map.of("taskId", taskId));
    }

    /** 查进度（前端 2s 轮询，不含条带明细） */
    @GetMapping("/{taskId}")
    public ApiResponse<Map<String, Object>> status(@PathVariable String taskId) {
        TaskRecord rec = taskService.get(taskId);
        if (rec == null) return ApiResponse.fail(404, "任务不存在");
        Map<String, Object> m = new HashMap<>();
        m.put("taskId", rec.taskId);
        m.put("type", rec.type.name());
        m.put("status", rec.status.name());
        m.put("progress", rec.progress);
        m.put("message", rec.message);
        return ApiResponse.ok(m);
    }

    /** 取完整结果（仅 SUCCEEDED） */
    @GetMapping("/{taskId}/result")
    public ApiResponse<?> result(@PathVariable String taskId) {
        TaskRecord rec = taskService.get(taskId);
        if (rec == null) return ApiResponse.fail(404, "任务不存在");
        if (rec.status != TaskRecord.Status.SUCCEEDED)
            return ApiResponse.fail(409, "任务尚未完成，当前状态：" + rec.status.name());
        return ApiResponse.ok(rec.result);
    }

    /** 取消任务 */
    @PostMapping("/{taskId}/cancel")
    public ApiResponse<Map<String, Object>> cancel(@PathVariable String taskId) {
        boolean ok = taskService.cancel(taskId);
        return ApiResponse.ok(Map.of("ok", ok));
    }

    /** 把已完成的仿真结果显式保存为任务（仿真完成默认不落库） */
    @PostMapping("/{taskId}/save-plan")
    public ApiResponse<Map<String, Object>> savePlan(@PathVariable String taskId,
                                                     @RequestBody(required = false) Map<String, Object> body) {
        try {
            String name = body == null ? null : (String) body.get("name");
            String planId = taskService.saveSimResult(taskId, name);
            return ApiResponse.ok(Map.of("planId", planId == null ? "" : planId));
        } catch (IllegalStateException e) {
            return ApiResponse.fail(400, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.fail(500, "保存失败：" + e.getMessage());
        }
    }

    /** 任务列表 */
    @GetMapping
    public ApiResponse<?> list(@RequestParam(required = false) String type) {
        TaskRecord.Type t = null;
        if (type != null && !type.isBlank()) {
            try { t = TaskRecord.Type.valueOf(type.toUpperCase()); }
            catch (IllegalArgumentException ignored) { }
        }
        return ApiResponse.ok(taskService.list(t));
    }

    /** 快速规划：直接查条带缓存（不实时算） */
    @GetMapping("/strips/query")
    public ApiResponse<?> queryStrips(
            @RequestParam(required = false) String bbox,
            @RequestParam(defaultValue = "500") int limit) {
        return ApiResponse.ok(stripService.sampleStrips(limit, bbox));
    }
}
