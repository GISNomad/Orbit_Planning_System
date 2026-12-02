package com.gisnomad.vgs.orbital.service;

import com.gisnomad.vgs.orbital.GeoTransforms;
import com.gisnomad.vgs.orbital.OrbitPropagator;
import com.gisnomad.vgs.orbital.SatColor;
import com.gisnomad.vgs.orbital.SatState;
import com.gisnomad.vgs.orbital.model.SensorConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 卫星跟踪服务：实时 CZML 生成 + 过境预报 + 过顶预报 + 鹰眼轻量星下点。
 *
 * <p>相比旧系统（cesiumlanguagewriter 生成 czml 文件落盘、提前缓存三天、跨天卡顿），
 * 本实现按需实时生成 CZML JSON 流：Satrec 传播 0.66μs/次，12 星 × 1 天 × 864 点
 * ≈ 1 万次 ≈ 7ms，完全不需要落盘/预生成；跨天只需前端换一个查询参数。
 */
@Service
public class TrackService {

    private static final Logger log = LoggerFactory.getLogger(TrackService.class);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    private final StripCacheService stripCache;

    public TrackService(StripCacheService stripCache) {
        this.stripCache = stripCache;
    }

    /** 采样步长(秒)：旧系统 100s，我们仍用 100s 保证轨道线平滑度且不致 CZML 过大 */
    private static final double CZML_STEP_SEC = 100.0;
    /** 预报采样步长(秒) */
    private static final double FORECAST_STEP_SEC = 30.0;
    /** 地球平均半径(km) */
    private static final double EARTH_R = 6371.0;

    // ------------------------------------------------------------------
    // 1. 实时 CZML
    // ------------------------------------------------------------------

    /**
     * 实时生成 CZML 数组（返回已解析的 List，由 Controller 直接 Jackson 序列化）。
     *
     * @param satIds 卫星 ID 列表，逗号分隔或重复参数
     * @param startMillis 起始 UTC 毫秒
     * @param hours 时间跨度小时
     */
    public List<Map<String, Object>> czml(Collection<String> satIds, long startMillis, int hours) {
        long endMillis = startMillis + (long) hours * 3600_000L;
        String startIso = iso(startMillis);
        String endIso = iso(endMillis);

        List<Map<String, Object>> doc = new ArrayList<>();
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", "document");
        document.put("version", "1.0");
        Map<String, Object> clock = new LinkedHashMap<>();
        clock.put("interval", startIso + "/" + endIso);
        clock.put("currentTime", startIso);
        clock.put("multiplier", 1);
        clock.put("range", "LOOP_STOP");
        clock.put("step", "SYSTEM_CLOCK_MULTIPLIER");
        document.put("clock", clock);
        doc.add(document);

        Map<String, SensorConfig> byId = new HashMap<>();
        for (SensorConfig s : stripCache.listSatellites()) byId.put(s.satId, s);

        int steps = (int) Math.ceil((endMillis - startMillis) / 1000.0 / CZML_STEP_SEC);
        for (String satId : satIds) {
            SensorConfig sat = byId.get(satId);
            if (sat == null) continue;
            String[] tle = sat.tleLines();
            OrbitPropagator prop;
            try {
                prop = new OrbitPropagator(tle[0], tle[1], tle[2]);
            } catch (Exception e) {
                log.warn("CZML 跳过 {}：TLE 解析失败 {}", satId, e.getMessage());
                continue;
            }

            // cartesian: [秒偏移, x, y, z, ...]，单位米（Cesium ECEF）
            List<Object> cartesian = new ArrayList<>((steps + 1) * 4);
            for (int i = 0; i <= steps; i++) {
                long t = startMillis + (long) (i * CZML_STEP_SEC * 1000);
                if (t > endMillis) break;
                try {
                    SatState st = prop.propagateAt(t);
                    // temeToEcef 内部已把 km 转成 m，别再乘 1000（否则坐标放大 1000 倍）
                    GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
                    cartesian.add(i * CZML_STEP_SEC);
                    cartesian.add(ecef.x);
                    cartesian.add(ecef.y);
                    cartesian.add(ecef.z);
                } catch (Exception e) {
                    log.warn("CZML 采样失败 {}/{}: {}", satId, i, e.getMessage());
                }
            }

            Map<String, Object> packet = new LinkedHashMap<>();
            packet.put("id", "Satellite/" + satId);
            packet.put("name", sat.satName != null ? sat.satName : satId);
            packet.put("availability", startIso + "/" + endIso);

            Map<String, Object> position = new LinkedHashMap<>();
            position.put("epoch", startIso);
            position.put("cartesian", cartesian);
            position.put("interpolationAlgorithm", "LAGRANGE");
            position.put("interpolationDegree", 5);
            packet.put("position", position);

            Map<String, Object> path = new LinkedHashMap<>();
            path.put("show", true);
            path.put("width", 1.5);
            path.put("resolution", 60);
            path.put("material", Map.of("solidColor", Map.of("color", Map.of("rgba", colorRgba(sat)))));
            packet.put("path", path);

            Map<String, Object> label = new LinkedHashMap<>();
            label.put("show", true);
            label.put("text", sat.satName != null ? sat.satName : satId);
            // 名称要一眼能看到：加粗、描边、半透明底衬，并抬到模型上方
            label.put("font", "600 13px \"Microsoft YaHei\",\"PingFang SC\",sans-serif");
            label.put("fillColor", Map.of("rgba", new int[]{150, 240, 255, 255}));
            label.put("outlineColor", Map.of("rgba", new int[]{0, 12, 26, 235}));
            label.put("outlineWidth", 3);
            label.put("style", "FILL_AND_OUTLINE");
            label.put("showBackground", true);
            label.put("backgroundColor", Map.of("rgba", new int[]{4, 18, 34, 175}));
            label.put("backgroundPadding", Map.of("cartesian2", new int[]{8, 4}));
            label.put("verticalOrigin", "BOTTOM");
            label.put("pixelOffset", Map.of("cartesian2", new int[]{0, -24}));
            packet.put("label", label);

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("show", true);
            point.put("pixelSize", 4);
            point.put("color", Map.of("rgba", colorRgba(sat)));
            point.put("outlineColor", Map.of("rgba", new int[]{255, 255, 255, 220}));
            point.put("outlineWidth", 1);
            packet.put("point", point);

            doc.add(packet);
        }
        log.info("实时 CZML：{} 星 × {} 点 = {} 采样，无落盘", satIds.size(), steps + 1, satIds.size() * (steps + 1));
        return doc;
    }

    /** 卫星颜色取库里 mps_satellite.sat_color，与条带、列表保持同一色 */
    private int[] colorRgba(SensorConfig sat) {
        return SatColor.rgba(sat.satColor, sat.satId, 255);
    }

    // ------------------------------------------------------------------
    // 2. 星下点轨迹（鹰眼轻量二维视图用，不建第二个 Cesium）
    // ------------------------------------------------------------------

    /** 返回 [{satId, points:[[lon,lat,altKm],...]}]，鹰眼 canvas 直接画 */
    public List<Map<String, Object>> groundTrack(Collection<String> satIds, long startMillis, int hours, int stepSec) {
        long endMillis = startMillis + (long) hours * 3600_000L;
        Map<String, SensorConfig> byId = new HashMap<>();
        for (SensorConfig s : stripCache.listSatellites()) byId.put(s.satId, s);

        int steps = Math.max(1, (int) ((endMillis - startMillis) / 1000.0 / stepSec));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String satId : satIds) {
            SensorConfig sat = byId.get(satId);
            if (sat == null) continue;
            String[] tle = sat.tleLines();
            OrbitPropagator prop;
            try { prop = new OrbitPropagator(tle[0], tle[1], tle[2]); }
            catch (Exception e) { continue; }

            List<Object> pts = new ArrayList<>(steps + 1);
            for (int i = 0; i <= steps; i++) {
                long t = startMillis + (long) i * stepSec * 1000L;
                if (t > endMillis) break;
                try {
                    SatState st = prop.propagateAt(t);
                    GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
                    GeoTransforms.Geodetic g = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
                    pts.add(Arrays.asList(round(g.lonDeg(), 5), round(g.latDeg(), 5), round(g.height / 1000, 1)));
                } catch (Exception ignore) { }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("satId", satId);
            m.put("name", sat.satName != null ? sat.satName : satId);
            m.put("color", SatColor.hex(sat.satColor, sat.satId));
            m.put("points", pts);
            out.add(m);
        }
        return out;
    }

    /** 单星当前星下点（鹰眼实时刷新，极轻量） */
    public Map<String, Object> subPoint(String satId, long millis) {
        for (SensorConfig sat : stripCache.listSatellites()) {
            if (!sat.satId.equals(satId)) continue;
            String[] tle = sat.tleLines();
            try {
                OrbitPropagator prop = new OrbitPropagator(tle[0], tle[1], tle[2]);
                SatState st = prop.propagateAt(millis);
                GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, millis);
                GeoTransforms.Geodetic g = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("satId", satId);
                m.put("lon", round(g.lonDeg(), 6));
                m.put("lat", round(g.latDeg(), 6));
                m.put("altKm", round(g.height / 1000, 2));
                m.put("speedKmS", round(st.velocityNorm(), 4));
                return m;
            } catch (Exception e) {
                return Map.of("satId", satId, "error", e.getMessage() == null ? "propagate failed" : e.getMessage());
            }
        }
        return Map.of("satId", satId, "error", "satellite not found");
    }

    // ------------------------------------------------------------------
    // 3. 过境预报（区域） / 过顶预报（点）
    // ------------------------------------------------------------------

    public static class ForecastRequest {
        /** 目标 WKT：POINT(lon lat) 或 POLYGON(...) */
        public String targetWkt;
        /** 卫星 ID 列表 */
        public List<String> satIds = new ArrayList<>();
        /** 起始时间(ms)，<=0 取当前 */
        public long startMillis;
        /** 预报天数 */
        public int days = 7;
        /** 最小仰角(度)，默认 10 */
        public double minElevation = 10;
        /** 最大侧摆(度)，0 表示用传感器配置 */
        public double maxTilt = 0;
    }

    /** 过境窗口 */
    public static class Pass {
        public String satId;
        public String satName;
        public long aos;          // 入站时间 AOS (ms)
        public long los;          // 出站时间 LOS (ms)
        public long tca;          // 最近点/过顶时刻 TCA (ms)
        public double maxElevation; // 最大仰角(度)
        public double minRangeKm;   // 最近斜距
        public double azimuth;      // 入站方位角(度，北起顺时针)
        public double tilt;         // 所需侧摆(度)
        public int sceneNum;        // 景数
        public String direction;    // 升轨/降轨
        private double firstLat;    // 过境首点纬度（判断升降轨，不序列化）
        private double lastLat;     // 过境末点纬度
    }

    /**
     * 过境预报：逐步传播卫星，计算相对目标的仰角，提取仰角 > 阈值的连续窗口。
     * 对 POINT 目标是"过顶预报"，对 POLYGON 是"区域过境预报"（取区域中心+包围盒判断）。
     */
    public List<Pass> forecast(ForecastRequest req) {
        long start = req.startMillis > 0 ? req.startMillis : System.currentTimeMillis();
        long end = start + (long) Math.max(1, req.days) * 86400_000L;
        double[] target = parseTarget(req.targetWkt);
        if (target == null) return new ArrayList<>();

        Map<String, SensorConfig> byId = new HashMap<>();
        for (SensorConfig s : stripCache.listSatellites()) byId.put(s.satId, s);

        List<Pass> passes = new ArrayList<>();
        long stepMs = (long) (FORECAST_STEP_SEC * 1000);
        for (String satId : req.satIds) {
            SensorConfig sat = byId.get(satId);
            if (sat == null) continue;
            String[] tle = sat.tleLines();
            OrbitPropagator prop;
            try { prop = new OrbitPropagator(tle[0], tle[1], tle[2]); }
            catch (Exception e) { continue; }

            boolean visible = false;
            Pass cur = null;
            double bestElev = -90, bestRange = Double.MAX_VALUE;
            long bestT = 0;
            for (long t = start; t <= end; t += stepMs) {
                try {
                    SatState st = prop.propagateAt(t);
                    GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
                    GeoTransforms.Geodetic g = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
                    double[] elevAz = elevationAzimuth(g.lonDeg(), g.latDeg(), g.height / 1000, target[0], target[1]);
                    double elev = elevAz[0];
                    if (elev >= req.minElevation) {
                        if (!visible) {
                            visible = true;
                            cur = new Pass();
                            cur.satId = satId;
                            cur.satName = sat.satName != null ? sat.satName : satId;
                            cur.aos = t;
                            cur.azimuth = elevAz[1];
                            cur.firstLat = g.latDeg();
                        }
                        if (elev > bestElev) { bestElev = elev; bestT = t; bestRange = elevAz[2]; }
                        cur.los = t;
                        cur.lastLat = g.latDeg();
                    } else if (visible) {
                        visible = false;
                        if (cur != null) {
                            finishPass(cur, sat, bestElev, bestRange, bestT);
                            passes.add(cur);
                            cur = null;
                        }
                        bestElev = -90; bestRange = Double.MAX_VALUE;
                    }
                } catch (Exception ignore) { }
            }
            if (cur != null) {
                finishPass(cur, sat, bestElev, bestRange, bestT);
                passes.add(cur);
            }
        }
        passes.sort(Comparator.comparingLong(p -> p.aos));
        log.info("过境预报：{} 星，{} 天，{} 次过境", req.satIds.size(), req.days, passes.size());
        return passes;
    }

    /** 收尾一次过境：最大仰角、最近斜距、TCA、所需侧摆、景数、升降轨 */
    private void finishPass(Pass cur, SensorConfig sat, double bestElev, double bestRange, long bestT) {
        cur.maxElevation = round(bestElev, 2);
        cur.minRangeKm = round(bestRange, 1);
        cur.tca = bestT;
        // 侧摆在 TCA 处最小：近似 tilt = 90° - 最大仰角，受传感器最大侧摆约束
        double maxTilt = sat.maxtilt > 0 ? sat.maxtilt : 45;
        cur.tilt = round(Math.max(0, Math.min(maxTilt, 90 - bestElev)), 2);
        // sen_scenelength 存的是分钟(库里 3.31)，过境时长是秒 → 除以 (分钟×60) 得景数
        double sceneLenMin = sat.senSceneLength > 0 ? sat.senSceneLength : 3.31;
        cur.sceneNum = (int) Math.ceil((cur.los - cur.aos) / 1000.0 / (sceneLenMin * 60));
        cur.direction = cur.lastLat >= cur.firstLat ? "升轨" : "降轨";
    }

    /** 经纬度对：兼容 "x y" 与 "x,y" 两种分隔 */
    private static final java.util.regex.Pattern COORD =
            java.util.regex.Pattern.compile("([-+]?\\d+(?:\\.\\d+)?)\\s*[,\\s]\\s*([-+]?\\d+(?:\\.\\d+)?)");
    /** WKT 类型前缀 */
    private static final java.util.regex.Pattern WKT_HEAD =
            java.util.regex.Pattern.compile("(?i)^\\s*(POINT|POLYGON|MULTIPOLYGON|LINESTRING)\\s*\\(");

    /**
     * 解析目标 WKT → 判定中心点。
     * POINT 直接取值；面状（POLYGON/MULTIPOLYGON）取所有顶点的**包络框中心**，
     * 而不是第一个顶点——大范围区域用角点会把预报整体带偏。
     */
    private double[] parseTarget(String wkt) {
        if (wkt == null || wkt.trim().isEmpty()) return null;
        if (!WKT_HEAD.matcher(wkt).find()) return null;
        java.util.regex.Matcher m = COORD.matcher(wkt);
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        int n = 0;
        double firstLon = 0, firstLat = 0;
        while (m.find()) {
            double lon = Double.parseDouble(m.group(1));
            double lat = Double.parseDouble(m.group(2));
            if (n == 0) { firstLon = lon; firstLat = lat; }
            minLon = Math.min(minLon, lon); maxLon = Math.max(maxLon, lon);
            minLat = Math.min(minLat, lat); maxLat = Math.max(maxLat, lat);
            n++;
        }
        if (n == 0) return null;
        if (n == 1) return new double[]{firstLon, firstLat};
        return new double[]{(minLon + maxLon) / 2, (minLat + maxLat) / 2};
    }

    /** 由星下点经纬高算对目标的仰角/方位角/斜距(km) */
    private double[] elevationAzimuth(double satLon, double satLat, double satAltKm, double tgtLon, double tgtLat) {
        double lat1 = Math.toRadians(tgtLat), lon1 = Math.toRadians(tgtLon);
        double lat2 = Math.toRadians(satLat), lon2 = Math.toRadians(satLon);
        double dLon = lon2 - lon1;
        double cosC = Math.sin(lat1) * Math.sin(lat2) + Math.cos(lat1) * Math.cos(lat2) * Math.cos(dLon);
        cosC = Math.max(-1, Math.min(1, cosC));
        double centralAngle = Math.acos(cosC);
        double groundKm = EARTH_R * centralAngle;

        // 目标点 ECEF
        GeoTransforms.Vec3 t = geodeticToEcef(tgtLon, tgtLat);
        // 卫星 ECEF（用星下点方向反推：地心到星下点单位向量 × (R+alt)）
        GeoTransforms.Vec3 s = geodeticToEcef(satLon, satLat);
        double sn = s.norm();
        double sr = EARTH_R + satAltKm;
        s.set(s.x / sn * sr, s.y / sn * sr, s.z / sn * sr);

        double dx = s.x - t.x, dy = s.y - t.y, dz = s.z - t.z;
        double rangeKm = Math.sqrt(dx * dx + dy * dy + dz * dz);
        // 局部 ENU 的 Up 分量
        double sinLat = Math.sin(lat1), cosLat = Math.cos(lat1);
        double sinLon = Math.sin(lon1), cosLon = Math.cos(lon1);
        double up = dx * cosLat * cosLon + dy * cosLat * sinLon + dz * sinLat;
        double north = -dx * sinLat * cosLon - dy * sinLat * sinLon + dz * cosLat;
        double east = -dx * sinLon + dy * cosLon;
        double elev = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, up / rangeKm))));
        double az = (Math.toDegrees(Math.atan2(east, north)) + 360) % 360;
        return new double[]{elev, az, rangeKm, groundKm};
    }

    private GeoTransforms.Vec3 geodeticToEcef(double lonDeg, double latDeg) {
        double lon = Math.toRadians(lonDeg), lat = Math.toRadians(latDeg);
        double cosLat = Math.cos(lat);
        return new GeoTransforms.Vec3(
                EARTH_R * cosLat * Math.cos(lon),
                EARTH_R * cosLat * Math.sin(lon),
                EARTH_R * Math.sin(lat));
    }

    // ------------------------------------------------------------------
    // 4. 过顶 / 过境：星下点穿越指定区域的时间窗
    //    旧系统用固定步长暴力扫，10km 的目标在 7 天跨度下很容易漏。
    //    这里按「到区域包围盒的距离」自适应步长：远离 60s，接近 0.5s，
    //    边界再用二分收敛到毫秒级，总计算量仍然只有几十万次传播。
    // ------------------------------------------------------------------

    /** 目标区域：矩形（过顶 10km 方框）或多边形（过境范围） */
    public static class Region {
        public final double minLon, maxLon, minLat, maxLat;
        private final List<List<double[]>> rings;

        private Region(double minLon, double maxLon, double minLat, double maxLat, List<List<double[]>> rings) {
            this.minLon = minLon; this.maxLon = maxLon; this.minLat = minLat; this.maxLat = maxLat;
            this.rings = rings;
        }

        /** 以某点为中心的方形区域（halfKm 为半边长，10km×10km 即 halfKm=5） */
        public static Region box(double lat, double lon, double halfKm) {
            double dLat = halfKm / 111.32;
            double dLon = halfKm / (111.32 * Math.max(0.08, Math.cos(Math.toRadians(lat))));
            return new Region(lon - dLon, lon + dLon, lat - dLat, lat + dLat, null);
        }

        public static Region ofWkt(String wkt) {
            List<List<double[]>> rings = parsePolygons(wkt);
            if (rings.isEmpty()) throw new IllegalArgumentException("范围 WKT 无法解析，需要 POLYGON/MULTIPOLYGON");
            double a = 180, b = -180, c = 90, d = -90;
            for (List<double[]> ring : rings) for (double[] p : ring) {
                a = Math.min(a, p[0]); b = Math.max(b, p[0]);
                c = Math.min(c, p[1]); d = Math.max(d, p[1]);
            }
            return new Region(a, b, c, d, rings);
        }

        public boolean contains(double lon, double lat) {
            if (lon < minLon || lon > maxLon || lat < minLat || lat > maxLat) return false;
            if (rings == null) return true;
            for (List<double[]> ring : rings) if (pointInRing(lon, lat, ring)) return true;
            return false;
        }

        /** 星下点到包围盒的近似距离(km)，仅用于决定采样步长 */
        double bboxDistanceKm(double lon, double lat) {
            double dLon = Math.max(0, Math.max(minLon - lon, lon - maxLon));
            double dLat = Math.max(0, Math.max(minLat - lat, lat - maxLat));
            double kx = 111.32 * Math.cos(Math.toRadians(lat));
            return Math.hypot(dLon * kx, dLat * 111.32);
        }
    }

    /** 一次区域穿越（星下点入境/出境） */
    public static class RegionWindow {
        public String satId;
        public String satName;
        public long enter;          // 入境时间(ms)
        public long exit;           // 出境时间(ms)
        public boolean inside;      // 查询时刻是否已经在区域内
        public long countdownSec;   // 距入境秒数；已在内为 0
        public long durationSec;    // 在区域内时长
    }

    /**
     * 计算各卫星星下点穿越区域的最近若干个时间窗。
     *
     * @param maxPerSat 每颗星最多返回几个窗口（过顶只关心最近一次，传 1）
     */
    public List<RegionWindow> regionWindows(Collection<String> satIds, Region region,
                                            long startMillis, int days, int maxPerSat) {
        long endMillis = startMillis + (long) days * 86400_000L;
        Map<String, SensorConfig> byId = new HashMap<>();
        for (SensorConfig s : stripCache.listSatellites()) byId.put(s.satId, s);

        List<RegionWindow> out = new ArrayList<>();
        for (String satId : satIds) {
            SensorConfig sat = byId.get(satId);
            if (sat == null) continue;
            String[] tle = sat.tleLines();
            OrbitPropagator prop;
            try { prop = new OrbitPropagator(tle[0], tle[1], tle[2]); }
            catch (Exception e) { continue; }

            List<long[]> spans = scanSpans(prop, region, startMillis, endMillis, maxPerSat);
            for (long[] sp : spans) {
                RegionWindow w = new RegionWindow();
                w.satId = satId;
                w.satName = sat.satName != null ? sat.satName : satId;
                w.enter = sp[0];
                w.exit = sp[1];
                w.inside = startMillis >= sp[0] && startMillis <= sp[1];
                w.countdownSec = Math.max(0, (sp[0] - startMillis) / 1000);
                w.durationSec = Math.max(0, (sp[1] - sp[0]) / 1000);
                out.add(w);
            }
        }
        out.sort(Comparator.comparingLong(w -> w.enter));
        log.info("区域穿越：{} 星，{} 天，命中 {} 段", satIds.size(), days, out.size());
        return out;
    }

    /** 自适应步长扫描，返回 [enter, exit] 数组 */
    private List<long[]> scanSpans(OrbitPropagator prop, Region region, long start, long end, int maxSpans) {
        List<long[]> spans = new ArrayList<>();
        long t = start;
        boolean inside = containsAt(prop, region, t);
        long enterT = inside ? t : 0;
        double[] lonlat = new double[2];

        while (t < end && spans.size() < maxSpans) {
            double dist = subLonLat(prop, t, lonlat) ? region.bboxDistanceKm(lonlat[0], lonlat[1]) : 1e9;
            long step = inside || dist < 600 ? 500 : (dist < 3000 ? 10_000 : 60_000);
            long nt = Math.min(t + step, end);
            if (nt <= t) break;
            boolean nInside = containsAt(prop, region, nt);

            if (!inside && nInside) {
                enterT = boundaryTime(prop, region, t, nt);
            } else if (inside && !nInside) {
                long exitT = boundaryTime(prop, region, t, nt);
                spans.add(new long[]{enterT, exitT});
            }
            inside = nInside;
            t = nt;
        }
        // 到窗口末尾仍在区域内
        if (inside && spans.size() < maxSpans) spans.add(new long[]{enterT, end});
        return spans;
    }

    private boolean containsAt(OrbitPropagator prop, Region region, long t) {
        double[] p = new double[2];
        return subLonLat(prop, t, p) && region.contains(p[0], p[1]);
    }

    /** 在 contains(tA) != contains(tB) 的区间里二分出边界时刻 */
    private long boundaryTime(OrbitPropagator prop, Region region, long a, long b) {
        boolean ia = containsAt(prop, region, a);
        for (int i = 0; i < 18 && b - a > 1; i++) {
            long m = a + (b - a) / 2;
            if (containsAt(prop, region, m) == ia) a = m; else b = m;
        }
        return b;
    }

    private boolean subLonLat(OrbitPropagator prop, long t, double[] out) {
        try {
            SatState st = prop.propagateAt(t);
            GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
            GeoTransforms.Geodetic g = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
            out[0] = g.lonDeg();
            out[1] = g.latDeg();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 从 WKT 里抽出所有最内层括号，即各个环 */
    private static List<List<double[]>> parsePolygons(String wkt) {
        List<List<double[]>> rings = new ArrayList<>();
        if (wkt == null) return rings;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(([^()]+)\\)").matcher(wkt);
        while (m.find()) {
            String body = m.group(1).trim();
            if (!body.matches("[-+\\d.,\\s]+")) continue;
            List<double[]> ring = new ArrayList<>();
            for (String pair : body.split(",")) {
                String[] xy = pair.trim().split("[\\s]+");
                if (xy.length < 2) continue;
                try { ring.add(new double[]{Double.parseDouble(xy[0]), Double.parseDouble(xy[1])}); }
                catch (NumberFormatException ignore) { }
            }
            if (ring.size() >= 3) rings.add(ring);
        }
        return rings;
    }

    /** 射线法判断点是否在环内 */
    private static boolean pointInRing(double lon, double lat, List<double[]> ring) {
        boolean in = false;
        for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
            double xi = ring.get(i)[0], yi = ring.get(i)[1];
            double xj = ring.get(j)[0], yj = ring.get(j)[1];
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------
    private static String iso(long millis) { return ISO.format(Instant.ofEpochMilli(millis)); }
    private static double round(double v, int scale) {
        double p = Math.pow(10, scale);
        return Math.round(v * p) / p;
    }
}
