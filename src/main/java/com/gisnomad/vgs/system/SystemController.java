package com.gisnomad.vgs.system;

import com.gisnomad.vgs.common.ApiResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 系统管理接口：日志审计、用户与权限。全部需要 JWT。 */
@RestController
@RequestMapping("/api/system")
public class SystemController {

    @Autowired private SystemService service;

    private ApiResponse<?> run(Action a) {
        try { return ApiResponse.ok(a.get()); }
        catch (IllegalArgumentException | IllegalStateException e) { return ApiResponse.fail(400, e.getMessage()); }
        catch (Exception e) { return ApiResponse.fail(500, "操作失败：" + e.getMessage()); }
    }
    @FunctionalInterface private interface Action { Object get() throws Exception; }

    /* 日志 */
    @GetMapping("/logs")
    public ApiResponse<?> logs(@RequestParam(defaultValue = "op") String type,
                               @RequestParam(required = false) String kw,
                               @RequestParam(required = false) String from,
                               @RequestParam(required = false) String to,
                               @RequestParam(defaultValue = "1") int page,
                               @RequestParam(defaultValue = "20") int size) {
        return run(() -> service.logs(type, kw, from, to, Math.max(1, page), Math.min(200, Math.max(1, size))));
    }
    @GetMapping("/logs/stats")
    public ApiResponse<?> logStats() { return run(service::logStats); }

    /* 用户 */
    @GetMapping("/users")
    public ApiResponse<?> users() { return run(service::users); }
    @PostMapping("/users")
    public ApiResponse<?> saveUser(@RequestBody Map<String, Object> body) {
        return run(() -> Map.of("id", service.saveUser(body)));
    }
    @PostMapping("/users/{id}/password")
    public ApiResponse<?> resetPassword(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return run(() -> { service.resetPassword(id, String.valueOf(body.get("password"))); return true; });
    }
    @DeleteMapping("/users/{id}")
    public ApiResponse<?> deleteUser(@PathVariable String id) {
        return run(() -> { service.deleteUser(id); return true; });
    }

    /* 角色 / 权限 */
    @GetMapping("/roles")
    public ApiResponse<?> roles() { return run(service::roles); }
    @PostMapping("/roles")
    public ApiResponse<?> saveRole(@RequestBody Map<String, Object> body) {
        return run(() -> Map.of("id", service.saveRole(body)));
    }
    @DeleteMapping("/roles/{id}")
    public ApiResponse<?> deleteRole(@PathVariable String id) {
        return run(() -> { service.deleteRole(id); return true; });
    }
    @GetMapping("/permissions")
    public ApiResponse<?> permissions() { return run(service::permissions); }
}
