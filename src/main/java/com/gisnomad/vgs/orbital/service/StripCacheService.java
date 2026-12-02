package com.gisnomad.vgs.orbital.service;

import com.gisnomad.vgs.orbital.*;
import com.gisnomad.vgs.orbital.model.SensorConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 条带缓存生成服务，迁移自 autoCreate/nodejs/index.js + featureSectionTask.js。
 *
 * <p>流程：读 mps_satellite/mps_sensor -> 构建 SGP4 -> 未来 N 天逐点采样 ->
 * 日照过滤 -> 生成条带 WKT -> 批量写 mps_feature_section_task。
 */
@Service
public class StripCacheService {

    private static final Logger log = LoggerFactory.getLogger(StripCacheService.class);
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.S");
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    /** Node 原逻辑的"接口锁"：同一时刻只允许一次生成 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final JdbcTemplate jdbc;

    public StripCacheService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isRunning() { return running.get(); }

    /**
     * 供前端下拉/卫星跟踪列表选择卫星：按卫星去重，一星一行。
     * 底层 loadSatellites 是「卫星×载荷」多行结构（条带计算需要每个载荷单独算），
     * 直接透出会让一星多载荷在列表里显示成多条，用户保存一次软删旧载荷又插新载荷时还会越攒越多。
     */
    public List<SensorConfig> listSatellites() {
        Map<String, SensorConfig> unique = new LinkedHashMap<>();
        for (SensorConfig s : loadSatellites()) unique.putIfAbsent(s.satId, s);
        return new ArrayList<>(unique.values());
    }

    /**
     * 采样已生成的条带几何，供地图预览。
     * bbox 为可选的经纬度范围 "minLon,minLat,maxLon,maxLat"，用于只取指定区域。
     */
    public List<Map<String, Object>> sampleStrips(int limit, String bbox) {
        StringBuilder sql = new StringBuilder(
                "SELECT ta_sat, ta_sen_id, ta_tilt, st_astext(ta_geometry) AS wkt " +
                "FROM mps_feature_section_task WHERE ta_geometry IS NOT NULL ");
        List<Object> args = new ArrayList<>();
        if (bbox != null && !bbox.isBlank()) {
            String[] p = bbox.split(",");
            if (p.length == 4) {
                try {
                    double minLon = Double.parseDouble(p[0]);
                    double minLat = Double.parseDouble(p[1]);
                    double maxLon = Double.parseDouble(p[2]);
                    double maxLat = Double.parseDouble(p[3]);
                    sql.append("AND st_intersects(ta_geometry, st_makeenvelope(?,?,?,?,4326)) ");
                    args.add(minLon); args.add(minLat); args.add(maxLon); args.add(maxLat);
                } catch (NumberFormatException ignored) {
                    // bbox 格式非法则忽略过滤
                }
            }
        }
        sql.append("LIMIT ?");
        args.add(Math.max(1, Math.min(limit, 5000)));
        return jdbc.query(sql.toString(), (rs, rowNum) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("satId", rs.getString("ta_sat"));
            m.put("senId", rs.getString("ta_sen_id"));
            m.put("tilt", rs.getFloat("ta_tilt"));
            m.put("wkt", rs.getString("wkt"));
            return m;
        }, args.toArray());
    }

    /** 生成条带主入口，返回本次写入条数 */
    public int generate(int daysAhead) {
        if (!running.compareAndSet(false, true)) {
            log.warn("条带生成正在进行中，跳过本次触发");
            return -1; // -1 表示被锁跳过（对齐 Node 的 "lock" 响应）
        }
        try {
            return doGenerate(daysAhead);
        } finally {
            running.set(false);
        }
    }

    private int doGenerate(int daysAhead) {
        List<SensorConfig> sats = loadSatellites();
        if (sats.isEmpty()) {
            log.warn("未找到任何卫星传感器配置");
            return 0;
        }
        log.info("开始生成条带，卫星数={}, 天数={}", sats.size(), daysAhead);

        // 清空旧数据（Node: DELETE FROM mps_feature_section_task）
        jdbc.update("DELETE FROM mps_feature_section_task");
        log.info("已清空 mps_feature_section_task");

        LocalDate today = LocalDate.now(CST);
        LocalDateTime startLdt = today.plusDays(1).atTime(8, 0);
        LocalDateTime endLdt = today.plusDays(daysAhead).atTime(8, 0);
        long startMillis = startLdt.atZone(CST).toInstant().toEpochMilli();
        long endMillis = endLdt.atZone(CST).toInstant().toEpochMilli();

        int total = 0;
        List<Object[]> batch = new ArrayList<>();
        for (SensorConfig sat : sats) {
            try {
                String[] tle = sat.tleLines();
                OrbitPropagator prop = new OrbitPropagator(tle[0], tle[1], tle[2]);
                total += computeStripesForSat(sat, prop, startMillis, endMillis, batch);
            } catch (Exception e) {
                log.error("卫星 {} 条带生成失败: {}", sat.satId, e.getMessage(), e);
            }
        }
        insertBatch(batch);
        log.info("条带生成完成，共 {} 条", total);
        return total;
    }

    /** 计算单颗卫星的条带 */
    private int computeStripesForSat(SensorConfig sat, OrbitPropagator prop,
                                     long startMillis, long endMillis, List<Object[]> batch) {
        int count = 0;
        double stepMs = Math.max(sat.senSceneLength, 0.1) * 1000.0;
        long t = startMillis;
        while (t <= endMillis) {
            SatState st = prop.propagateAt(t);
            GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
            GeoTransforms.Geodetic sub = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
            // 日照过滤（Node: isDayLight）
            if (!SolarCalc.isDaylight(sub.lonDeg(), sub.latitude, t)) {
                t += (long) stepMs;
                continue;
            }
            long tEnd = t + (long) stepMs;
            // 侧摆角：sensor 类型为 1 时按 sen_view/sen_angle
            double tilt = 0;
            if ("1".equals(sat.satType)) {
                tilt = "右".equals(sat.senView) ? sat.senAngle : -sat.senAngle;
            }
            String wkt = StripGeometry.stripeWkt(sat, prop, t, tEnd, tilt, sat.senSceneLength);
            // 过滤跨 180° 经线的异常条带（Node: min_X[3]-min_X[0]>350 && 跨0）
            if (wkt.length() > 135 && !spansGlobe(wkt)) {
                String id = UUID.randomUUID().toString();
                java.sql.Timestamp tsStart = java.sql.Timestamp.valueOf(
                        LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t - 8 * 3600_000), CST));
                java.sql.Timestamp tsEnd = java.sql.Timestamp.valueOf(
                        LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(tEnd - 8 * 3600_000), CST));
                batch.add(new Object[] { id, tsStart, tsEnd, sat.senId, sat.satId,
                        wkt, (float) tilt, sat.senCxms, (float) (stepMs / 60000.0) });
                count++;
            }
            t += (long) stepMs;
        }
        return count;
    }

    /** 粗略判断条带是否跨越全球（经度跨度>350 且跨 0°） */
    private boolean spansGlobe(String wkt) {
        // 提取所有经度，取 min/max
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (String token : wkt.replace("POLYGON((", "").replace("))", "").split(",")) {
            String[] xy = token.trim().split("\\s+");
            if (xy.length >= 1) {
                try {
                    double lon = Double.parseDouble(xy[0]);
                    min = Math.min(min, lon); max = Math.max(max, lon);
                } catch (NumberFormatException ignored) { }
            }
        }
        return (max - min > 350) && (min * max < 0);
    }

    private void insertBatch(List<Object[]> batch) {
        if (batch.isEmpty()) return;
        String sql = "INSERT INTO mps_feature_section_task(ta_id,ta_startdate,ta_enddate," +
                "ta_sen_id,ta_sat,ta_geometry,ta_tilt,ta_cxms,ta_range) " +
                "VALUES(?,?,?,?,?,st_geomfromtext(?,4326),?,?,?)";
        jdbc.batchUpdate(sql, batch);
    }

    /** 从库加载卫星+传感器配置 */
    private List<SensorConfig> loadSatellites() {
        String sql = "SELECT a.sat_id, a.sat_name, a.type, a.sat_tle, a.sat_color, " +
                "b.sen_id, b.sen_name, b.sen_cxms, b.sen_width, b.sen_scenelength, " +
                "b.sen_angle, b.sen_view, b.sen_tilt, b.sen_resolution " +
                "FROM mps_satellite a INNER JOIN mps_sensor b ON a.sat_id=b.sat_id " +
                // 保存卫星时旧载荷会被软删；不过滤 isdel 会让软删载荷继续参与跟踪列表和条带计算
                "WHERE a.sat_tle IS NOT NULL AND (b.isdel IS NULL OR b.isdel <> '1') ORDER BY a.sat_id";
        return jdbc.query(sql, (rs, rowNum) -> {
            SensorConfig s = new SensorConfig();
            s.satId = rs.getString("sat_id");
            s.satName = rs.getString("sat_name");
            s.satType = rs.getString("type");
            s.satTle = rs.getString("sat_tle");
            s.satColor = rs.getString("sat_color");
            s.senId = rs.getString("sen_id");
            s.senName = rs.getString("sen_name");
            s.senCxms = rs.getString("sen_cxms");
            s.senWidth = rs.getDouble("sen_width");
            s.senResolution = rs.getString("sen_resolution");
            s.senSceneLength = rs.getDouble("sen_scenelength");
            String angle = rs.getString("sen_angle");
            s.senAngle = parseAngle(angle);
            s.senView = rs.getString("sen_view");
            // sen_tilt 才是库里登记的实际侧摆能力（旧系统 Satellite 详情页展示的就是它）
            s.senTilt = rs.getDouble("sen_tilt");
            return s;
        });
    }

    /** sen_angle 可能是 "10" 或 "10度" 等，提取数字 */
    private double parseAngle(String v) {
        if (v == null || v.trim().isEmpty()) return 0;
        StringBuilder sb = new StringBuilder();
        for (char c : v.trim().toCharArray()) {
            if (Character.isDigit(c) || c == '.' || c == '-') sb.append(c);
            else break;
        }
        try { return Double.parseDouble(sb.toString()); } catch (Exception e) { return 0; }
    }
}
