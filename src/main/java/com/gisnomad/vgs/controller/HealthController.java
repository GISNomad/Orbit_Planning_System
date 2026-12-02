package com.gisnomad.vgs.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 底座健康检查接口，验证工程可独立启动。
 */
@RestController
public class HealthController {

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "UP");
        result.put("app", "orbit-planning-system");
        result.put("purpose", "遥感卫星任务规划平台");
        return result;
    }
}
