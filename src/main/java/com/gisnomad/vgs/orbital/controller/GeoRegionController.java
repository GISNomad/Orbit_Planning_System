package com.gisnomad.vgs.orbital.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 行政区划数据（cm_china_area，PostGIS geometry），供三维页面「行政区划选择」使用。
 *
 * <p>旧系统是一个独立的 easyui 树窗口；这里只提供两级只读接口：
 * 按 pid 取子级（懒加载）、按 id 取简化后的面 WKT。
 */
@RestController
@RequestMapping("/api/geo")
public class GeoRegionController {

    private final JdbcTemplate jdbc;

    public GeoRegionController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 中国节点 id，缺省从它开始列省级 */
    private static final String CHINA = "185";

    @GetMapping("/regions")
    public ResponseEntity<?> regions(@RequestParam(required = false) String pid,
                                     @RequestParam(required = false) String q) {
        String parent = (pid == null || pid.isEmpty()) ? CHINA : pid;
        try {
            List<Map<String, Object>> rows;
            if (q != null && !q.trim().isEmpty()) {
                rows = jdbc.queryForList(
                        "select id, title, level, centerlon, centerlat from cm_china_area " +
                        "where title like ? order by level, sort limit 60", "%" + q.trim() + "%");
            } else {
                rows = jdbc.queryForList(
                        "select id, title, level, centerlon, centerlat from cm_china_area " +
                        "where pid = ? order by sort, title", parent);
            }
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", r.get("id"));
                m.put("title", r.get("title"));
                m.put("level", r.get("level"));
                m.put("centerLon", r.get("centerlon"));
                m.put("centerLat", r.get("centerlat"));
                m.put("hasChild", hasChild(String.valueOf(r.get("id"))));
                out.add(m);
            }
            return ResponseEntity.ok(out);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /** 取某个行政区划的面（简化 0.01°≈1km，避免几十万点的原始边界） */
    @GetMapping("/region-wkt")
    public ResponseEntity<?> regionWkt(@RequestParam String id) {
        try {
            Double lon = null, lat = null;
            String title = null;
            try {
                Map<String, Object> meta = jdbc.queryForMap(
                        "select title, centerlon, centerlat from cm_china_area where id = ?", id);
                title = meta.get("title") == null ? null : String.valueOf(meta.get("title"));
                lon = meta.get("centerlon") == null ? null : ((Number) meta.get("centerlon")).doubleValue();
                lat = meta.get("centerlat") == null ? null : ((Number) meta.get("centerlat")).doubleValue();
            } catch (Exception ignore) { }

            String wkt = jdbc.query(
                    "select ST_AsText(ST_SimplifyPreserveTopology(ngeometry, 0.01)) " +
                    "from cm_china_area where id = ? and ngeometry is not null",
                    rs -> rs.next() ? rs.getString(1) : null, id);
            if (wkt == null) {
                return ResponseEntity.badRequest().body(Map.of("error", "该行政区划没有面数据"));
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", title);
            m.put("centerLon", lon);
            m.put("centerLat", lat);
            m.put("wkt", wkt);
            return ResponseEntity.ok(m);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private boolean hasChild(String id) {
        try {
            Integer n = jdbc.queryForObject(
                    "select count(1) from cm_china_area where pid = ?", Integer.class, id);
            return n != null && n > 0;
        } catch (Exception e) {
            return false;
        }
    }
}
