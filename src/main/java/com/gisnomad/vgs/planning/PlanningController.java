package com.gisnomad.vgs.planning;

import com.gisnomad.vgs.common.ApiResponse;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 任务规划接口。
 *
 * <p>典型流程：query 拿到会话与条带列表 → 逐条 adjust 调侧摆/前后时间（每次都回传最新覆盖率）
 * → save 落库。会话存在服务端，前端调整时只传变的那一条，不用把整批几何来回搬。
 */
@RestController
@RequestMapping("/api/planning")
public class PlanningController {

    private final PlanningService service;

    public PlanningController(PlanningService service) {
        this.service = service;
    }

    /** 查询条带（fast 查缓存 / realtime 实时算） */
    @PostMapping("/query")
    public ApiResponse<?> query(@RequestBody PlanningService.QueryReq req) {
        try {
            return ApiResponse.ok(service.query(req));
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail(400, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.fail(500, "查询失败：" + e.getMessage());
        }
    }

    /** 调整单条：侧摆 / 开始 / 结束 / 是否勾选，返回最新整体覆盖 */
    @PostMapping("/adjust")
    public ApiResponse<?> adjust(@RequestBody PlanningService.AdjustReq req) {
        try {
            return ApiResponse.ok(service.adjust(req));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ApiResponse.fail(400, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.fail(500, "调整失败：" + e.getMessage());
        }
    }

    /** 保存为任务（任务管理模块的数据来源） */
    @PostMapping("/save")
    public ApiResponse<?> save(@RequestBody PlanningService.SaveReq req) {
        try {
            return ApiResponse.ok(service.save(req));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ApiResponse.fail(400, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.fail(500, "保存失败：" + e.getMessage());
        }
    }

    /** 已保存的规划任务列表 */
    @GetMapping("/tasks")
    public ApiResponse<?> tasks(@RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(service.listPlans(limit));
    }

    /** 规划任务详情（含条带明细） */
    @GetMapping("/tasks/{planId}")
    public ApiResponse<?> task(@PathVariable String planId) {
        Map<String, Object> m = service.getPlan(planId);
        return m == null ? ApiResponse.fail(404, "规划任务不存在") : ApiResponse.ok(m);
    }

    /** 归档（软删除） */
    @DeleteMapping("/tasks/{planId}")
    public ApiResponse<?> delete(@PathVariable String planId) {
        return ApiResponse.ok(Map.of("ok", service.deletePlan(planId)));
    }
}
