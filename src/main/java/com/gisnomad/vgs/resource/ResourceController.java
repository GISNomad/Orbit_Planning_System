package com.gisnomad.vgs.resource;

import com.gisnomad.vgs.common.ApiResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 资源管理接口：卫星 / 传感器 / 地面站 CRUD + TLE 拉取校验。
 * 全部需要 JWT（SecurityConfig 的 anyRequest().authenticated()）。
 */
@RestController
@RequestMapping("/api/resource")
public class ResourceController {

    private final ResourceService service;

    public ResourceController(ResourceService service) {
        this.service = service;
    }

    private ApiResponse<?> run(Action a) {
        try {
            return ApiResponse.ok(a.get());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ApiResponse.fail(400, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.fail(500, "操作失败：" + e.getMessage());
        }
    }

    @FunctionalInterface
    private interface Action { Object get() throws Exception; }

    /* ---------- 卫星 ---------- */

    @GetMapping("/satellites")
    public ApiResponse<?> satellites(@RequestParam(required = false) String kw,
                                     @RequestParam(required = false) String type,
                                     @RequestParam(required = false) String group) {
        return run(() -> service.listSatellites(kw, type, group));
    }

    @GetMapping("/groups")
    public ApiResponse<?> groups() {
        return run(service::groups);
    }

    @GetMapping("/satellites/{id}")
    public ApiResponse<?> satellite(@PathVariable String id) {
        return run(() -> {
            Map<String, Object> d = service.satelliteDetail(id);
            if (d == null) throw new IllegalArgumentException("卫星不存在");
            return d;
        });
    }

    @PostMapping("/satellites")
    public ApiResponse<?> saveSatellite(@RequestBody Map<String, Object> body) {
        return run(() -> Map.of("id", service.saveSatellite(body)));
    }

    @DeleteMapping("/satellites/{id}")
    public ApiResponse<?> deleteSatellite(@PathVariable String id) {
        return run(() -> { service.deleteSatellite(id); return true; });
    }

    @PostMapping("/satellites/{id}/toggle")
    public ApiResponse<?> toggleSatellite(@PathVariable String id) {
        return run(() -> { service.toggleSatellite(id); return true; });
    }

    /** 唯一性校验：field=sat_id|noradcatid，value=值，excludeId=编辑时排除自身 */
    @GetMapping("/check-code")
    public ApiResponse<?> checkCode(@RequestParam String field,
                                    @RequestParam String value,
                                    @RequestParam(required = false) String excludeId) {
        return run(() -> Map.of("exists", service.codeExists(field, value, excludeId)));
    }

    /* ---------- 地面站 ---------- */

    @GetMapping("/stations")
    public ApiResponse<?> stations() {
        return run(service::listStations);
    }

    @GetMapping("/stations/{id}")
    public ApiResponse<?> station(@PathVariable String id) {
        return run(() -> {
            Map<String, Object> d = service.stationDetail(id);
            if (d == null) throw new IllegalArgumentException("地面站不存在");
            return d;
        });
    }

    @PostMapping("/stations")
    public ApiResponse<?> saveStation(@RequestBody Map<String, Object> body) {
        return run(() -> Map.of("id", service.saveStation(body)));
    }

    @DeleteMapping("/stations/{id}")
    public ApiResponse<?> deleteStation(@PathVariable String id) {
        return run(() -> { service.deleteStation(id); return true; });
    }

    /* ---------- TLE ---------- */

    /** 按 NORAD 编号拉取 TLE */
    @GetMapping("/tle/fetch")
    public ApiResponse<?> fetchTle(@RequestParam String norad) {
        return run(() -> Map.of("tle", service.fetchTle(norad)));
    }

    /** 校验两行根数格式 */
    @PostMapping("/tle/check")
    public ApiResponse<?> checkTle(@RequestBody Map<String, Object> body) {
        return run(() -> service.checkTle(String.valueOf(body.get("tle"))));
    }
}
