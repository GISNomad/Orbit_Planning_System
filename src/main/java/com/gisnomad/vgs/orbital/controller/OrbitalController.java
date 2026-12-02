package com.gisnomad.vgs.orbital.controller;

import com.gisnomad.vgs.orbital.service.MissionSimService;
import com.gisnomad.vgs.orbital.service.StripCacheService;
import com.gisnomad.vgs.orbital.service.TrackService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 遥感轨道计算 HTTP 接口，对齐原两个 Node 服务端点。
 * 全部走 JWT 鉴权（见 SecurityConfig）。
 */
@RestController
@RequestMapping("/api/orbital")
public class OrbitalController {

    private final StripCacheService stripCacheService;
    private final MissionSimService missionSimService;
    private final TrackService trackService;

    public OrbitalController(StripCacheService stripCacheService, MissionSimService missionSimService,
                             TrackService trackService) {
        this.stripCacheService = stripCacheService;
        this.missionSimService = missionSimService;
        this.trackService = trackService;
    }

    /** 保活，对齐 Node GET /?hotheap */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "running");
        m.put("generating", stripCacheService.isRunning());
        return m;
    }

    /** 触发条带生成，对齐 Node GET /?触发dowork */
    @PostMapping("/strip/generate")
    public ResponseEntity<Map<String, Object>> generateStrip(
            @RequestParam(defaultValue = "6") int daysAhead) {
        int n = stripCacheService.generate(daysAhead);
        Map<String, Object> m = new LinkedHashMap<>();
        if (n == -1) {
            m.put("status", "lock");
            m.put("message", "条带生成正在进行中");
        } else {
            m.put("status", "success");
            m.put("inserted", n);
        }
        return ResponseEntity.ok(m);
    }

    /** 卫星+传感器列表（供前端下拉） */
    @GetMapping("/satellites")
    public Object satellites() {
        return stripCacheService.listSatellites();
    }

    /** 采样已生成条带，供地图预览；bbox=minLon,minLat,maxLon,maxLat */
    @GetMapping("/strips/sample")
    public Object sampleStrips(
            @RequestParam(defaultValue = "500") int limit,
            @RequestParam(required = false) String bbox) {
        return stripCacheService.sampleStrips(limit, bbox);
    }

    /* ==================== 卫星跟踪（实时 CZML，取代旧系统落盘缓存三天） ==================== */

    /** 实时生成 CZML：satIds 逗号分隔；startMillis 缺省当前；hours 缺省 24 */
    @GetMapping("/track/czml")
    public Object trackCzml(@RequestParam String satIds,
                            @RequestParam(required = false, defaultValue = "0") long startMillis,
                            @RequestParam(defaultValue = "24") int hours) {
        long start = startMillis > 0 ? startMillis : System.currentTimeMillis();
        return trackService.czml(splitIds(satIds), start, Math.max(1, Math.min(168, hours)));
    }

    /** 鹰眼轻量星下点轨迹（不建第二个 Cesium，canvas 直接画） */
    @GetMapping("/track/ground-track")
    public Object groundTrack(@RequestParam String satIds,
                              @RequestParam(required = false, defaultValue = "0") long startMillis,
                              @RequestParam(defaultValue = "3") int hours,
                              @RequestParam(defaultValue = "120") int stepSec) {
        long start = startMillis > 0 ? startMillis : System.currentTimeMillis();
        return trackService.groundTrack(splitIds(satIds), start,
                Math.max(1, Math.min(168, hours)), Math.max(30, stepSec));
    }

    /** 单星当前星下点（鹰眼实时刷新用） */
    @GetMapping("/track/subpoint")
    public Object subPoint(@RequestParam String satId,
                           @RequestParam(required = false, defaultValue = "0") long millis) {
        long t = millis > 0 ? millis : System.currentTimeMillis();
        return trackService.subPoint(satId, t);
    }

    /** 过境/过顶预报 */
    @PostMapping("/track/forecast")
    public Object forecast(@RequestBody TrackService.ForecastRequest req) {
        if (req.targetWkt == null || req.targetWkt.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "targetWkt 不能为空"));
        }
        if (req.satIds == null || req.satIds.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "satIds 不能为空"));
        }
        return trackService.forecast(req);
    }

    private List<String> splitIds(String s) {
        return Arrays.stream(s.split("[,;]"))
                .map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    /**
     * 过顶预报：地图上选一点，扩成 (2*halfKm)² 的方框，返回每颗星最近一次星下点穿越。
     * halfKm 默认 5，即 10km×10km。
     */
    @GetMapping("/track/overhead")
    public ResponseEntity<?> overhead(@RequestParam String satIds,
                                      @RequestParam double lat,
                                      @RequestParam double lon,
                                      @RequestParam(defaultValue = "5") double halfKm,
                                      @RequestParam(required = false) Long startMillis,
                                      @RequestParam(defaultValue = "7") int days) {
        List<String> ids = splitIds(satIds);
        if (ids.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "satIds 不能为空"));
        long start = startMillis != null && startMillis > 0 ? startMillis : System.currentTimeMillis();
        int d = Math.max(1, Math.min(30, days));
        TrackService.Region region = TrackService.Region.box(lat, lon, Math.max(0.5, halfKm));
        return ResponseEntity.ok(trackService.regionWindows(ids, region, start, d, 1));
    }

    /** 过境预报：给定范围（WKT），返回每颗星星下点的入境/出境时间窗 */
    @PostMapping("/track/region-passes")
    public ResponseEntity<?> regionPasses(@RequestBody Map<String, Object> body) {
        Object wkt = body.get("wkt");
        if (wkt == null || String.valueOf(wkt).trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "wkt 不能为空"));
        }
        Object satIds = body.get("satIds");
        List<String> ids = satIds instanceof List<?> l
                ? l.stream().map(String::valueOf).toList()
                : splitIds(String.valueOf(satIds == null ? "" : satIds));
        if (ids.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "satIds 不能为空"));

        long start = body.get("startMillis") instanceof Number n ? n.longValue() : System.currentTimeMillis();
        int days = body.get("days") instanceof Number n ? Math.max(1, Math.min(30, n.intValue())) : 7;
        int maxPerSat = body.get("maxPerSat") instanceof Number n ? Math.max(1, Math.min(10, n.intValue())) : 3;
        try {
            TrackService.Region region = TrackService.Region.ofWkt(String.valueOf(wkt));
            return ResponseEntity.ok(trackService.regionWindows(ids, region, start, days, maxPerSat));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 全覆盖仿真，对齐 Node POST /sim */
    @PostMapping("/sim")
    public ResponseEntity<?> simulate(@RequestBody MissionSimService.SimRequest req) {
        if (req.missionWkt == null || req.missionWkt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "missionWkt 不能为空"));
        }
        if (req.satellites == null || req.satellites.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "satellites 不能为空"));
        }
        if (req.startMillis <= 0) {
            req.startMillis = System.currentTimeMillis();
        }
        return ResponseEntity.ok(missionSimService.simulate(req));
    }
}
