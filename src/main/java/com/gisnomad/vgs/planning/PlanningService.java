package com.gisnomad.vgs.planning;

import com.gisnomad.vgs.orbital.*;
import com.gisnomad.vgs.orbital.model.SensorConfig;
import com.gisnomad.vgs.orbital.model.SimResult;
import com.gisnomad.vgs.orbital.service.MissionSimService;
import com.gisnomad.vgs.orbital.service.StripCacheService;
import com.vividsolutions.jts.geom.Geometry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 任务规划服务：按任务区查出一批「零侧摆」条带，交给使用者调侧摆与前后时间，
 * 实时回算覆盖面积/比例，确认后落库（任务管理模块的数据来源）。
 *
 * <p>两种取数模式：
 * <ul>
 *   <li><b>fast</b>（快速）：查 {@code mps_feature_section_task} 缓存。缓存里是 3.31 s 一景的碎片带，
 *       先用 SQL 窗口函数把碎片按「间隔 &gt; 90 s 断开」聚成一次过境，再按过境时段用 SGP4
 *       重算整条带几何。好处是过境时刻不用扫，毫秒级拿到窗口。</li>
 *   <li><b>realtime</b>（实时）：直接从 TLE 推 5 天，按 60 s 粗扫找窗口、10 s 细扫收边界。</li>
 * </ul>
 *
 * <p>两种模式产出的条带口径一致（都是 tilt=0 的整条过境带），差别只在过境时刻的来源。
 *
 * <p>分类沿用旧系统（mission.js）：条带与任务区<b>相交</b>的算「过轨条带」，
 * 不相交但在最大侧摆可达距离内的算「机会条带」——后者要靠调侧摆才够得到。
 */
@Service
public class PlanningService {

    private static final Logger log = LoggerFactory.getLogger(PlanningService.class);
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 碎片带聚成一次过境的断开阈值 */
    private static final long PASS_GAP_MS = 90_000L;
    /** 快速模式：缓存锚点区间前后各留的余量，边界仍由 SGP4 精扫 */
    private static final long ANCHOR_PAD_MS = 600_000L;
    /**
     * 缓存表时间偏移。{@code mps_feature_section_task.ta_startdate} 写入时做了 {@code t - 8h}
     * 再按 CST 取字面值（见 StripCacheService#computeStripesForSat），存进去的是 UTC 字面时间，
     * 比北京时间早 8 小时。条带几何本身是按真实时刻算的，所以读出来必须补回 8 小时，
     * 否则拿这个时间去跑 SGP4 会差出半圈轨道，条带落到地球另一边。
     */
    private static final long CACHE_TIME_OFFSET_MS = 8 * 3600_000L;
    /** 实时模式粗扫步长 */
    private static final long SCAN_STEP_MS = 60_000L;
    /** 边界细化步长 */
    private static final long FINE_STEP_MS = 10_000L;
    /** 会话有效期 */
    private static final long SESSION_TTL_MS = 30 * 60_000L;
    /** 单次查询返回上限，防止 5 天全量把前端卡死 */
    private static final int MAX_STRIPES = 400;

    /**
     * 四至裁剪的外扩量（度）。约一个采样步长（0.83 s × 7.5 km/s ≈ 6.2 km），
     * 只为了让条带端点落在任务区外一格，否则多边形末端正好压在边界上，
     * 最后那几公里的覆盖会算丢（实测掉 0.24 个百分点）。
     */
    private static final double PAD_DEG = 0.06;

    private final CoverageEngine coverage = new CoverageEngine();
    private final StripCacheService stripCache;
    private final JdbcTemplate jdbc;

    /** 规划会话：查询结果留在服务端，调整时只传改的那一条 */
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public PlanningService(StripCacheService stripCache, JdbcTemplate jdbc) {
        this.stripCache = stripCache;
        this.jdbc = jdbc;
    }

    /** 老库升级：任务表补一列保存「选了哪些卫星及配置」，不强制人工执行 DDL */
    @PostConstruct
    public void ensureSchema() {
        // 库版本不支持 ADD COLUMN IF NOT EXISTS，直接加；列已存在时会报重复列，忽略即可
        try {
            jdbc.execute("ALTER TABLE vgs_plan_task ADD COLUMN pt_sat_json text");
        } catch (Exception e) {
            log.info("vgs_plan_task.pt_sat_json 已存在或跳过升级：{}", e.getMessage());
        }
        // 仿真条带可能是 MultiPolygon（碎带合并后），旧列限制成 Polygon 会插不进去
        try {
            jdbc.execute("ALTER TABLE vgs_plan_stripe ALTER COLUMN ps_geometry TYPE geometry(Geometry,4326) USING ps_geometry::geometry");
        } catch (Exception e) {
            log.info("vgs_plan_stripe.ps_geometry 类型升级跳过：{}", e.getMessage());
        }
    }

    /* ==================== 数据结构 ==================== */

    public static class QueryReq {
        public String missionWkt;
        public List<String> satIds;        // 空表示全部
        public String mode = "fast";       // fast | realtime
        public long startMillis;           // 0 表示现在
        public int days = 5;
    }

    public static class AdjustReq {
        public String sessionId;
        public String stripeId;
        public Double tilt;                // 新侧摆角，带符号：正=右摆，负=左摆
        public Long startMillis;           // 新开始（毫秒）
        public Long endMillis;             // 新结束
        public Boolean selected;           // 是否参与覆盖统计
        /** true = 忽略 tilt 的符号，由系统在 ±|tilt| 里挑覆盖大的那个 */
        public Boolean autoSign;
    }

    public static class SaveReq {
        public String sessionId;
        public String name;
        public String remark;
        public String operator;
    }

    /** 一条条带（一次过境的整条） */
    public static class Stripe {
        public String id;
        public String satId;
        public String satName;
        /** 卫星显示色 #rrggbb，取自 mps_satellite.sat_color */
        public String satColor;
        public String senId;
        public String senName;
        public long startMillis;          // 裁剪后的实际成像起点
        public long endMillis;            // 裁剪后的实际成像终点
        /** 未裁剪的整段过境窗口：调侧摆时从这里重新裁，避免越裁越短 */
        public transient long passStart;
        public transient long passEnd;
        public double tilt;
        public double maxTilt;
        public String kind;               // pass（过轨）| chance（机会）
        public String wkt;                // 原始条带几何
        public String clipWkt;            // 与任务区相交部分（展示/落库）
        public double coverArea;          // 与任务区相交面积 m²
        public double coverPercent;
        transient double deg2;            // 平方度（内部算术用）
        public int sceneNum;
        public double distDeg;            // 与任务区最近距离（度），机会条带才有意义
        /** 轨道高度与幅宽（米），前端做侧摆预览时换算横向偏移用 */
        public double altM;
        public double swathM;
        public boolean selected = true;
        public boolean adjusted;          // 是否被使用者改过
    }

    public static class QueryResp {
        public String sessionId;
        public String mode;
        public long startMillis;
        public long endMillis;
        public double missionArea;
        public double coverArea;
        public double coverPercent;
        public int stripeCount;
        public int passCount;
        public int chanceCount;
        public List<Stripe> stripes = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
        public long elapsedMs;
    }

    public static class AdjustResp {
        public Stripe stripe;
        public double coverArea;
        public double coverPercent;
        public int selectedCount;
        public int passCount;
        public int chanceCount;
    }

    private static class Session {
        String id;
        String missionWkt;
        String mode;
        long startMillis;
        long endMillis;
        Geometry mission;
        double missionArea;      // 平方度（JTS 平面口径）
        double areaScale = 1;    // 平方度 → 平方米
        Map<String, SensorConfig> sats = new LinkedHashMap<>();
        List<String> satIds = new ArrayList<>();   // 本次勾选的卫星（含配置），保存时写入任务头
        List<Stripe> stripes = new ArrayList<>();
        double coverArea;
        double coverPercent;
        long touched;
    }

    /* ==================== 1. 查询 ==================== */

    public QueryResp query(QueryReq req) {
        long begin = System.currentTimeMillis();
        if (req.missionWkt == null || req.missionWkt.isBlank())
            throw new IllegalArgumentException("missionWkt 不能为空");
        Geometry mission = coverage.read(req.missionWkt);
        double missionArea = mission.getArea();

        long t0;
        long t1;
        int days;
        if ("fast".equalsIgnoreCase(req.mode)) {
            // 快速模式只读条带缓存（目前预生成到今天起第 5 天），超界必然查不到数据，
            // 因此在入口就钳到这个窗口；实时模式不受此限制。
            long todayStart = LocalDate.now(CST).atStartOfDay(CST).toInstant().toEpochMilli();
            long lastEnd = todayStart + 5L * 86400_000L;
            t0 = Math.min(Math.max(req.startMillis > 0 ? req.startMillis : todayStart, todayStart), lastEnd - 86400_000L);
            days = Math.max(1, Math.min(req.days <= 0 ? 5 : req.days, 5));
            long requestedEnd = t0 + (long) days * 86400_000L;
            if (requestedEnd > lastEnd) {
                days = Math.max(1, (int) ((lastEnd - t0) / 86400_000L));
                requestedEnd = t0 + (long) days * 86400_000L;
            }
            t1 = requestedEnd;
        } else {
            t0 = req.startMillis > 0 ? req.startMillis : System.currentTimeMillis();
            days = Math.max(1, Math.min(req.days <= 0 ? 5 : req.days, 30));
            t1 = t0 + (long) days * 86400_000L;
        }

        // 卫星清单：同步轨道不适用过境条带模型，直接摘掉
        List<SensorConfig> all = stripCache.listSatellites();
        Set<String> want = req.satIds == null ? null : new HashSet<>(req.satIds);
        List<SensorConfig> active = new ArrayList<>();
        QueryResp resp = new QueryResp();
        for (SensorConfig s : all) {
            if (want != null && !want.isEmpty() && !want.contains(s.satId)) continue;
            OrbitKind.Info oi = OrbitKind.of(s);
            if (oi.isSynchronous()) {
                resp.warnings.add(String.format("卫星 %s 为%s（周期 %s），不适用过境条带规划，已跳过。",
                        s.satName != null ? s.satName : s.satId, oi.kindText(), oi.periodText()));
                continue;
            }
            active.add(s);
        }
        if (active.isEmpty()) {
            resp.warnings.add("没有可用于规划的卫星。");
            resp.sessionId = "";
            return resp;
        }

        boolean fast = !"realtime".equalsIgnoreCase(req.mode);
        resp.mode = fast ? "fast" : "realtime";

        // 逐星取过境窗口 → 生成零侧摆整条带
        List<Stripe> stripes = new ArrayList<>();
        for (SensorConfig sat : active) {
            try {
                List<long[]> wins = fast
                        ? fastWindows(sat, mission, t0, t1)
                        : realtimeWindows(sat, mission, t0, t1);
                if (wins.isEmpty()) continue;
                double maxTilt = maxTiltOf(sat);
                double reachDeg = reachDegrees(sat, maxTilt);
                OrbitPropagator prop = propagator(sat);
                for (long[] w : wins) {
                    Stripe st = buildStripe(sat, prop, w[0], w[1], 0, mission, reachDeg);
                    if (st != null) stripes.add(st);
                }
            } catch (Exception e) {
                log.warn("卫星 {} 过境扫描失败: {}", sat.satId, e.getMessage());
                resp.warnings.add("卫星 " + sat.satId + " 过境扫描失败：" + e.getMessage());
            }
        }

        // 排序：时间升序；超出上限时优先保留过轨条带
        stripes.sort(Comparator.comparingLong(s -> s.startMillis));
        if (stripes.size() > MAX_STRIPES) {
            resp.warnings.add(String.format("命中 %d 条，超过单次返回上限 %d 条，已只保留靠前的过轨条带。",
                    stripes.size(), MAX_STRIPES));
            List<Stripe> keep = new ArrayList<>();
            for (Stripe s : stripes) if ("pass".equals(s.kind)) keep.add(s);
            for (Stripe s : stripes) {
                if (keep.size() >= MAX_STRIPES) break;
                if ("pass".equals(s.kind) || keep.contains(s)) continue;
                keep.add(s);
            }
            keep.sort(Comparator.comparingLong(s -> s.startMillis));
            stripes = keep;
        }

        Session se = new Session();
        se.id = UUID.randomUUID().toString().replace("-", "");
        se.missionWkt = req.missionWkt;
        se.mode = resp.mode;
        se.startMillis = t0;
        se.endMillis = t1;
        se.mission = mission;
        se.missionArea = missionArea;
        se.areaScale = areaScaleOf(mission);
        se.stripes = stripes;
        for (SensorConfig s : active) {
            se.sats.put(s.satId, s);
            se.satIds.add(s.satId);
        }
        recompute(se);
        pruneSessions();
        sessions.put(se.id, se);

        resp.sessionId = se.id;
        resp.startMillis = t0;
        resp.endMillis = t1;
        resp.missionArea = missionArea * se.areaScale;
        resp.coverArea = se.coverArea;
        resp.coverPercent = se.coverPercent;
        resp.stripes = stripes;
        resp.stripeCount = stripes.size();
        resp.passCount = countKind(stripes, "pass");
        resp.chanceCount = countKind(stripes, "chance");
        resp.elapsedMs = System.currentTimeMillis() - begin;
        log.info("规划查询[{}]：卫星 {} 颗，条带 {} 条（过轨 {}/机会 {}），覆盖 {}%，耗时 {} ms",
                resp.mode, active.size(), stripes.size(), resp.passCount, resp.chanceCount,
                String.format("%.2f", resp.coverPercent), resp.elapsedMs);
        return resp;
    }

    /**
     * 快速模式：查缓存里「落在任务区可达范围内」的碎片带，按时间聚成过境窗口。
     *
     * <p>注意不能只按「间隔 &gt; 90 s 断开」聚类——缓存是全天连续采样的（3.31 s 一景），
     * 间隔永远小于阈值，整段日照会连成一次 40 多分钟的假过境。所以先用
     * {@code ta_geometry && 任务区扩展框} 把无关碎片滤掉（走 gist 索引），
     * 剩下的天然就是「卫星在任务区附近」的那几段，聚类才有意义。
     */
    private List<long[]> fastWindows(SensorConfig sat, Geometry mission, long t0, long t1) {
        double reach = reachDegrees(sat, maxTiltOf(sat)) + sat.senWidth / 2.0 / 111_320.0 + 0.3;
        String sql =
                "WITH s AS (" +
                "  SELECT ta_startdate, ta_enddate," +
                "         lag(ta_enddate) OVER (ORDER BY ta_startdate) AS prev_end" +
                "  FROM mps_feature_section_task" +
                "  WHERE ta_sat = ? AND ta_startdate >= ? AND ta_startdate < ?" +
                "    AND ta_geometry && ST_Expand(ST_GeomFromText(?,4326), ?)" +
                "), g AS (" +
                "  SELECT ta_startdate, ta_enddate," +
                "         sum(CASE WHEN prev_end IS NULL" +
                "                   OR ta_startdate > prev_end + interval '90 seconds'" +
                "              THEN 1 ELSE 0 END)" +
                "         OVER (ORDER BY ta_startdate) AS grp" +
                "  FROM s" +
                ") " +
                "SELECT min(ta_startdate) AS a, max(ta_enddate) AS b FROM g GROUP BY grp ORDER BY a";
        LocalDateTime lo = LocalDateTime.ofInstant(Instant.ofEpochMilli(t0 - CACHE_TIME_OFFSET_MS), CST);
        LocalDateTime hi = LocalDateTime.ofInstant(Instant.ofEpochMilli(t1 - CACHE_TIME_OFFSET_MS), CST);
        // 缓存只用来定位「过境大概发生在什么时候」，窗口边界统一用 SGP4 重扫，
        // 保证和实时模式同一口径（都是「星下点进入任务区可达范围」的时段）。
        List<long[]> anchors = new ArrayList<>();
        jdbc.query(sql, rs -> {
            java.sql.Timestamp a = rs.getTimestamp("a");
            java.sql.Timestamp b = rs.getTimestamp("b");
            if (a == null || b == null) return;
            long s = a.toLocalDateTime().atZone(CST).toInstant().toEpochMilli() + CACHE_TIME_OFFSET_MS;
            long e = b.toLocalDateTime().atZone(CST).toInstant().toEpochMilli() + CACHE_TIME_OFFSET_MS;
            if (e > s) anchors.add(new long[] { s, e });
        }, sat.satId, java.sql.Timestamp.valueOf(lo), java.sql.Timestamp.valueOf(hi),
                mission.toText(), reach);

        List<long[]> out = new ArrayList<>();
        for (long[] a : anchors) {
            long[] w = refineWindow(sat, mission,
                    Math.max(t0, a[0] - ANCHOR_PAD_MS), Math.min(t1, a[1] + ANCHOR_PAD_MS));
            if (w != null && w[1] > w[0]) out.add(w);
        }
        if (out.isEmpty()) {
            log.debug("fastWindows {} 无窗口（{} 个锚点，{} ~ {}）", sat.satId, anchors.size(), lo, hi);
        } else {
            log.info("fastWindows {}：{} 个锚点 → {} 个窗口，首个 {} ~ {}", sat.satId, anchors.size(),
                    out.size(), TS.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(out.get(0)[0]), CST)),
                    TS.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(out.get(0)[1]), CST)));
        }
        return out;
    }

    /**
     * 在给定区间内扫出「星下点位于任务区可达范围内」的连续时段。
     * 快速模式（锚点区间）与实时模式（整个仿真窗口）共用，保证两者窗口口径一致。
     */
    private long[] refineWindow(SensorConfig sat, Geometry mission, long lo, long hi) {
        OrbitPropagator prop = propagator(sat);
        double reach = reachDegrees(sat, maxTiltOf(sat))
                + sat.senWidth / 2.0 / 111_320.0 + 0.2;
        com.vividsolutions.jts.geom.Envelope env = mission.getEnvelopeInternal();

        Long first = null, last = null;
        for (long t = lo; t <= hi; t += SCAN_STEP_MS) {
            if (subSatNear(prop, t, env, reach)) {
                if (first == null) first = t;
                last = t;
            }
        }
        if (first == null) return null;
        long s = first, e = Math.min(hi, last + SCAN_STEP_MS);
        for (long t = Math.max(lo, first - SCAN_STEP_MS); t < first; t += FINE_STEP_MS) {
            if (subSatNear(prop, t, env, reach)) { s = t; break; }
        }
        for (long t = e; t > last; t -= FINE_STEP_MS) {
            if (!subSatNear(prop, t, env, reach)) { e = t; break; }
        }
        return new long[] { s, e };
    }

    /**
     * 实时模式：从 TLE 推。60 s 粗扫找「星下点进入任务区可达范围」的连续区间，再 10 s 收边界。
     * 不按 0° 条带是否相交来扫，否则调了侧摆的机会就全漏了。
     */
    private List<long[]> realtimeWindows(SensorConfig sat, Geometry mission, long t0, long t1) {
        OrbitPropagator prop = propagator(sat);
        double reach = reachDegrees(sat, maxTiltOf(sat))
                + sat.senWidth / 2.0 / 111_320.0 + 0.2;   // 加条带半宽与一点余量
        com.vividsolutions.jts.geom.Envelope env = mission.getEnvelopeInternal();

        List<long[]> out = new ArrayList<>();
        Long start = null, prev = null;
        for (long t = t0; t <= t1; t += SCAN_STEP_MS) {
            boolean near = subSatNear(prop, t, env, reach);
            if (near) {
                if (start == null) start = t;
                prev = t;
            } else if (start != null) {
                out.add(new long[] { refineStart(prop, start, env, reach, t), refineEnd(prop, prev, env, reach, t) });
                start = null;
            }
        }
        if (start != null) out.add(new long[] { start, prev + SCAN_STEP_MS });
        return out;
    }

    private long refineStart(OrbitPropagator prop, long from, com.vividsolutions.jts.geom.Envelope env,
                             double reach, long until) {
        long lo = Math.max(from - SCAN_STEP_MS, 0), hi = from;
        for (long t = lo; t < hi; t += FINE_STEP_MS) {
            if (subSatNear(prop, t, env, reach)) return t;
        }
        return from;
    }

    private long refineEnd(OrbitPropagator prop, long from, com.vividsolutions.jts.geom.Envelope env,
                           double reach, long until) {
        for (long t = from; t < Math.min(until + SCAN_STEP_MS, from + SCAN_STEP_MS); t += FINE_STEP_MS) {
            if (!subSatNear(prop, t, env, reach)) return t;
        }
        return from + SCAN_STEP_MS;
    }

    private boolean subSatNear(OrbitPropagator prop, long t,
                               com.vividsolutions.jts.geom.Envelope env, double reachDeg) {
        try {
            SatState st = prop.propagateAt(t);
            GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
            GeoTransforms.Geodetic g = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
            double lon = g.lonDeg(), lat = g.latDeg();
            double dLon = Math.max(0, Math.max(env.getMinX() - lon, lon - env.getMaxX()));
            double dLat = Math.max(0, Math.max(env.getMinY() - lat, lat - env.getMaxY()));
            return Math.hypot(dLon, dLat) <= reachDeg;
        } catch (Exception e) {
            return false;
        }
    }

    /* ==================== 2. 单条带构造与分类 ==================== */

    private Stripe buildStripe(SensorConfig sat, OrbitPropagator prop, long s, long e,
                               double tilt, Geometry mission, double reachDeg) {
        String wkt;
        Geometry g;
        long ws = s, we = e;
        try {
            Trimmed tr = trimToMission(sat, prop, s, e, tilt, mission);
            wkt = tr.wkt;
            ws = tr.start;
            we = tr.end;
            g = repair(coverage.read(wkt));
        } catch (Exception ex) {
            log.debug("条带构造失败 {}：{}", sat.satId, ex.getMessage());
            return null;
        }
        if (g == null || g.isEmpty() || g.getArea() <= 0) return null;

        Stripe st = new Stripe();
        st.id = UUID.randomUUID().toString().replace("-", "");
        st.satId = sat.satId;
        st.satName = sat.satName;
        st.satColor = SatColor.hex(sat.satColor, sat.satId);
        st.senId = sat.senId;
        st.senName = sat.senName;
        st.startMillis = ws;
        st.endMillis = we;
        st.passStart = s;
        st.passEnd = e;
        st.tilt = tilt;
        st.maxTilt = maxTiltOf(sat);
        st.altM = orbitAltitude(sat);
        st.swathM = sat.senWidth;
        st.wkt = wkt;
        st.distDeg = distanceDeg(g, mission);

        Geometry inter = intersectOf(g, mission);
        if (inter == null && st.distDeg < 1.0) {
            log.debug("条带[{}] dist={}° 但求交为空（valid={}, area={}）",
                    sat.satId, String.format("%.3f", st.distDeg), g.isValid(),
                    String.format("%.4f", g.getArea()));
        }
        boolean hit = inter != null && !inter.isEmpty() && inter.getArea() > 1e-12;
        if (hit) {
            st.kind = "pass";
            st.clipWkt = inter.toString();
            st.deg2 = inter.getArea();
            st.coverArea = st.deg2;
        } else {
            // 不相交：只有在侧摆可达范围内才算「机会条带」
            if (st.distDeg > reachDeg) return null;
            st.kind = "chance";
            st.clipWkt = null;
            st.deg2 = 0;
            st.coverArea = 0;
        }
        st.sceneNum = sceneNum(sat, we - ws);
        return st;
    }

    /* ---------- 按任务区四至裁剪条带长度 ---------- */

    /** 裁剪结果：条带实际时间窗与对应几何 */
    private static final class Trimmed {
        long start, end;
        String wkt;
    }

    /**
     * 把一条完整过境条带裁到「任务区四至 + 半个幅宽」的范围内。
     *
     * <p>不经裁剪时一条条带按整段过境窗口生成，动辄一两千公里，地图上像一条跨省的蛇，
     * 景数也跟着虚高。这里按任务区外接矩形的四至（minLon/minLat/maxLon/maxLat）裁：
     * 逐采样点判断条带左右边缘的包围盒与外扩后的矩形是否相交，取最长的一段连续命中区间，
     * 时间窗与几何一起收窄，两者始终对得上。
     *
     * <p>机会条带本身不与任务区相交，四至裁剪会落空，退一步按「纬度带」裁——
     * 也就是保留与任务区同纬度的那一段，正是侧摆能够够到它的位置；
     * 连纬度都对不上的（远在别处的过境），只保留最近点前后各 10 个采样的短条带。
     */
    private Trimmed trimToMission(SensorConfig sat, OrbitPropagator prop,
                                  long s, long e, double tilt, Geometry mission) {
        Trimmed r = new Trimmed();
        r.start = s;
        r.end = e;
        com.vividsolutions.jts.geom.Envelope env = mission.getEnvelopeInternal();
        double pad = PAD_DEG;
        double minX = env.getMinX() - pad, maxX = env.getMaxX() + pad;
        double minY = env.getMinY() - pad, maxY = env.getMaxY() + pad;

        double step = geoStep(sat);
        double all = (e - s) / 1000.0;
        List<StripGeometry.EdgePoint> edges = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        for (double tSec = 0; tSec <= all; tSec += step) {
            long t = s + Math.round(tSec * 1000);
            try {
                SatState st = prop.propagateAt(t);
                edges.add(StripGeometry.computeEdge(sat, st, t, tilt));
                times.add(t);
            } catch (Exception ex) {
                break;
            }
        }
        if (edges.size() < 2) {
            r.wkt = stripe(sat, prop, s, e, tilt);
            return r;
        }
        if (times.get(times.size() - 1) < e) {
            try {
                SatState st = prop.propagateAt(e);
                edges.add(StripGeometry.computeEdge(sat, st, e, tilt));
                times.add(e);
            } catch (Exception ignored) {
            }
        }

        int n = edges.size();
        boolean[] inBox = new boolean[n];
        boolean[] inBand = new boolean[n];
        for (int i = 0; i < n; i++) {
            StripGeometry.EdgePoint p = edges.get(i);
            double l1 = Math.min(p.leftLon, p.rightLon), h1 = Math.max(p.leftLon, p.rightLon);
            double a1 = Math.min(p.leftLat, p.rightLat), a2 = Math.max(p.leftLat, p.rightLat);
            inBox[i] = !(h1 < minX || l1 > maxX || a2 < minY || a1 > maxY);
            inBand[i] = !(a2 < minY || a1 > maxY);
        }
        int[] run = longestRun(inBox);
        if (run == null) run = longestRun(inBand);
        if (run == null) {
            double cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
            int best = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                StripGeometry.EdgePoint p = edges.get(i);
                double d = Math.hypot((p.leftLon + p.rightLon) / 2 - cx, (p.leftLat + p.rightLat) / 2 - cy);
                if (d < bd) { bd = d; best = i; }
            }
            run = new int[] { Math.max(0, best - 10), Math.min(n - 1, best + 10) };
        }
        // 两端各补一个采样点：让条带端点略微越过任务区，避免末端正好压在边界上
        int lo = Math.max(0, run[0] - 1);
        int hi = Math.min(n - 1, run[1] + 1);
        r.start = times.get(lo);
        r.end = times.get(hi);
        r.wkt = StripGeometry.toWkt(edges.subList(lo, hi + 1));
        return r;
    }

    /** 最长的连续 true 区间，长度不足 2 视为没有 */
    private int[] longestRun(boolean[] flags) {
        int bs = -1, bl = 0, i = 0;
        while (i < flags.length) {
            if (!flags[i]) { i++; continue; }
            int j = i;
            while (j < flags.length && flags[j]) j++;
            if (j - i > bl) { bl = j - i; bs = i; }
            i = j;
        }
        return (bs < 0 || bl < 2) ? null : new int[] { bs, bs + bl - 1 };
    }

    private double distanceDeg(Geometry g, Geometry mission) {
        try {
            return g.distance(mission);
        } catch (Exception e) {
            return Double.MAX_VALUE;
        }
    }

    /** 最大侧摆可达的地面距离（度），供机会条带判定与提示 */
    private double reachDegrees(SensorConfig sat, double maxTilt) {
        double alt = orbitAltitude(sat);
        return alt * Math.tan(Math.toRadians(Math.max(1, Math.min(maxTilt, 80)))) / 111_320.0;
    }

    private double orbitAltitude(SensorConfig sat) {
        if (sat.cachedAltitude > 0) return sat.cachedAltitude;
        try {
            OrbitKind.Info oi = OrbitKind.of(sat);
            if (oi.altitudeKm > 0) {
                sat.cachedAltitude = oi.altitudeKm * 1000.0;
                return sat.cachedAltitude;
            }
        } catch (Exception ignored) {
        }
        return 500_000.0;
    }

    /* ==================== 3. 调整 ==================== */

    public AdjustResp adjust(AdjustReq req) {
        Session se = sessions.get(req.sessionId);
        if (se == null) throw new IllegalStateException("规划会话已过期，请重新查询");
        Stripe target = null;
        for (Stripe s : se.stripes) if (s.id.equals(req.stripeId)) { target = s; break; }
        if (target == null) throw new IllegalArgumentException("条带不存在");

        SensorConfig sat = se.sats.get(target.satId);
        if (sat == null) throw new IllegalStateException("卫星配置缺失：" + target.satId);
        OrbitPropagator prop = propagator(sat);

        double tilt = req.tilt != null ? req.tilt : target.tilt;
        double cap = maxTiltOf(sat);
        if (tilt > cap) tilt = cap;
        if (tilt < -cap) tilt = -cap;

        // 只调侧摆时，从「未裁剪的整段过境窗口」重新裁一次长度：
        // 直接用当前（已裁短的）窗口会越裁越短，几轮下来条带就没了。
        boolean timeGiven = req.startMillis != null || req.endMillis != null;
        long s0, e0;
        if (timeGiven) {
            s0 = req.startMillis != null ? req.startMillis : target.startMillis;
            e0 = req.endMillis != null ? req.endMillis : target.endMillis;
        } else {
            s0 = target.passStart > 0 ? target.passStart : target.startMillis;
            e0 = target.passEnd > 0 ? target.passEnd : target.endMillis;
        }
        if (e0 <= s0) throw new IllegalArgumentException("条带结束时间必须晚于开始时间");

        // 侧摆方向由使用者控制：正=右摆、负=左摆，都落在 ±最大侧摆角之内。
        // 只有显式传 autoSign=true 时才由系统在 ±|tilt| 里挑覆盖大的那个。
        if (Boolean.TRUE.equals(req.autoSign) && Math.abs(tilt) > 1e-6) {
            tilt = pickTiltSign(sat, prop, s0, e0, Math.abs(tilt), se.mission);
        }

        String wkt;
        Geometry g;
        long ws = s0, we = e0;
        try {
            if (timeGiven) {
                // 使用者显式给了起止时间就照办，不再按四至裁，免得他设的长度又被改掉
                wkt = stripe(sat, prop, s0, e0, tilt);
            } else {
                Trimmed tr = trimToMission(sat, prop, s0, e0, tilt, se.mission);
                wkt = tr.wkt;
                ws = tr.start;
                we = tr.end;
            }
            g = repair(coverage.read(wkt));
            if (g == null) throw new IllegalStateException("条带几何无效，请调整侧摆或时间");
        } catch (Exception ex) {
            throw new IllegalStateException("条带重构失败：" + ex.getMessage());
        }

        target.tilt = Math.round(tilt * 100) / 100.0;
        target.startMillis = ws;
        target.endMillis = we;
        target.wkt = wkt;
        target.sceneNum = sceneNum(sat, we - ws);
        target.adjusted = true;
        target.distDeg = distanceDeg(g, se.mission);

        Geometry inter = intersectOf(g, se.mission);
        boolean hit = inter != null && !inter.isEmpty() && inter.getArea() > 1e-12;
        target.kind = hit ? "pass" : "chance";
        target.clipWkt = hit ? inter.toString() : null;
        target.deg2 = hit ? inter.getArea() : 0;
        target.coverArea = target.deg2 * se.areaScale;
        if (req.selected != null) target.selected = req.selected;

        recompute(se);
        se.touched = System.currentTimeMillis();

        AdjustResp r = new AdjustResp();
        r.stripe = target;
        r.coverArea = se.coverArea;
        r.coverPercent = se.coverPercent;
        r.passCount = countKind(se.stripes, "pass");
        r.chanceCount = countKind(se.stripes, "chance");
        for (Stripe s : se.stripes) if (s.selected) r.selectedCount++;
        return r;
    }

    /** 切换某条是否参与覆盖统计 */
    public AdjustResp select(String sessionId, String stripeId, boolean selected) {
        AdjustReq req = new AdjustReq();
        req.sessionId = sessionId;
        req.stripeId = stripeId;
        req.selected = selected;
        return adjust(req);
    }

    /**
     * 侧摆方向选择：同一个侧摆角向左摆和向右摆落到完全不同的地面位置。
     * 使用者调的是「摆多少度」，摆向哪边由几何决定，所以这里两个方向各算一次取覆盖大的。
     */
    private double pickTiltSign(SensorConfig sat, OrbitPropagator prop, long s, long e,
                                double absTilt, Geometry mission) {
        double pos = coverOfTilt(sat, prop, s, e, absTilt, mission);
        double neg = coverOfTilt(sat, prop, s, e, -absTilt, mission);
        return neg > pos + 1 ? -absTilt : absTilt;
    }

    private double coverOfTilt(SensorConfig sat, OrbitPropagator prop, long s, long e,
                               double tilt, Geometry mission) {
        try {
            Geometry g = repair(coverage.read(stripe(sat, prop, s, e, tilt)));
            Geometry inter = intersectOf(g, mission);
            return inter == null ? 0 : inter.getArea();
        } catch (Exception e2) {
            log.debug("侧摆 {}° 覆盖计算异常：{}", tilt, e2.getMessage());
            return 0;
        }
    }

    /**
     * 求交。**不用 {@code Geometry.intersects()} 做判定**——JTS 1.13 对这类
     * 「300+ 顶点、跨 30° 纬度」的细长条带会误判不相交（PostGIS 对同一 WKT 判定为相交、
     * 距离 0），直接算交集再看面积是否为正更可靠。
     */
    private Geometry intersectOf(Geometry g, Geometry mission) {
        if (g == null || mission == null) return null;
        try {
            if (g.getEnvelopeInternal().intersection(mission.getEnvelopeInternal()).isNull()) return null;
        } catch (Exception ignored) {
        }
        try {
            Geometry inter = g.intersection(mission);
            if (inter == null || inter.isEmpty() || inter.getArea() <= 1e-12) return null;
            return inter;
        } catch (Exception e) {
            log.debug("求交异常：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 条带多边形由「左边缘下行 + 右边缘上行」拼成，极端侧摆下两侧可能自相交，
     * JTS 求交会抛 TopologyException。buffer(0) 是标准的自相交修复手法。
     */
    private Geometry repair(Geometry g) {
        if (g == null) return null;
        try {
            if (g.isValid()) return g;
            Geometry fixed = g.buffer(0);
            return fixed == null || fixed.isEmpty() ? null : fixed;
        } catch (Exception e) {
            log.debug("几何修复失败：{}", e.getMessage());
            return null;
        }
    }

    /* ==================== 4. 覆盖统计 ==================== */

    /** 全量并集重算：任务规划不像仿真按时间顺序扣减，条带由使用者挑选，可能互相重叠 */
    private void recompute(Session se) {
        List<Geometry> parts = new ArrayList<>();
        for (Stripe st : se.stripes) {
            if (!st.selected) continue;
            try {
                Geometry g = repair(coverage.read(st.wkt));
                Geometry inter = intersectOf(g, se.mission);
                if (inter != null && inter.getArea() > 1e-12) parts.add(inter);
            } catch (Exception ignored) {
            }
        }
        Geometry u = null;
        for (Geometry p : parts) {
            try {
                u = u == null ? p : u.union(p);
            } catch (Exception e) {
                log.debug("条带并集失败: {}", e.getMessage());
            }
        }
        double deg2 = u == null ? 0 : u.getArea();
        se.coverArea = deg2 * se.areaScale;
        se.coverPercent = se.missionArea > 0
                ? Math.max(0, Math.min(100, deg2 / se.missionArea * 100)) : 0;
        // 单条的 coverPercent 统一按任务区面积折算
        for (Stripe st : se.stripes) {
            st.coverArea = st.deg2 * se.areaScale;
            st.coverPercent = se.missionArea > 0
                    ? Math.round(st.deg2 / se.missionArea * 10000) / 100.0 : 0;
        }
    }

    /* ==================== 5. 保存 ==================== */

    public Map<String, Object> save(SaveReq req) {
        Session se = sessions.get(req.sessionId);
        if (se == null) throw new IllegalStateException("规划会话已过期，请重新查询");
        // 只落库过轨条带：机会条带（侧摆够得到但不相交）不进历史任务
        List<Stripe> picked = new ArrayList<>();
        for (Stripe s : se.stripes) if (s.selected && "pass".equals(s.kind)) picked.add(s);
        if (picked.isEmpty()) throw new IllegalArgumentException("没有可保存的过轨条带，请先勾选过轨条带");
        picked.sort(Comparator.comparingLong(s -> s.startMillis));

        String planId = UUID.randomUUID().toString().replace("-", "");
        String name = req.name != null && !req.name.isBlank() ? req.name.trim()
                : "规划任务 " + LocalDateTime.now(CST).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        double coverArea = se.coverArea;
        double coverPercent = se.coverPercent;
        int sceneNum = 0;
        for (Stripe s : picked) sceneNum += s.sceneNum;

        List<SensorConfig> chosenSats = new ArrayList<>();
        for (String sid : se.satIds) {
            SensorConfig c = se.sats.get(sid);
            if (c != null) chosenSats.add(c);
        }
        jdbc.update("INSERT INTO vgs_plan_task(pt_id,pt_name,pt_mode,pt_mission_wkt,pt_start,pt_end," +
                        "pt_mission_area,pt_cover_area,pt_cover_percent,pt_stripe_num,pt_scene_num," +
                        "pt_status,pt_source,pt_creator,pt_remark,pt_sat_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                planId, name, se.mode, se.missionWkt,
                toTs(se.startMillis), toTs(se.endMillis),
                se.missionArea * se.areaScale, coverArea, coverPercent, picked.size(), sceneNum,
                "SAVED", "vgs", req.operator, req.remark, satJson(chosenSats));

        int seq = 0;
        for (Stripe s : picked) {
            jdbc.update("INSERT INTO vgs_plan_stripe(ps_id,pt_id,ps_seq,ps_sat,ps_sen,ps_start,ps_end," +
                            "ps_tilt,ps_geometry,ps_cover_area,ps_cover_percent,ps_scene_num,ps_kind,ps_selected) " +
                            "VALUES(?,?,?,?,?,?,?,?,st_geomfromtext(?,4326),?,?,?,?,?)",
                    s.id, planId, ++seq, s.satId, s.senId, toTs(s.startMillis), toTs(s.endMillis),
                    s.tilt, s.wkt, s.coverArea, s.coverPercent, s.sceneNum, s.kind, true);
        }
        log.info("规划任务已保存 {}：{} 条带，覆盖 {}%", planId, picked.size(),
                String.format("%.2f", coverPercent));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("planId", planId);
        m.put("name", name);
        m.put("stripeNum", picked.size());
        m.put("sceneNum", sceneNum);
        m.put("coverPercent", coverPercent);
        m.put("coverArea", coverArea);
        return m;
    }

    /**
     * 把仿真结果落库（由结果页「保存为任务」显式触发），和规划任务共用 vgs_plan_task / vgs_plan_stripe。
     * pt_source='sim'，pt_mode 放算法名；卫星与侧摆配置随任务头存 pt_sat_json。
     */
    public String saveSimulation(MissionSimService.SimRequest req, MissionSimService.SimSummary sum) {
        return saveSimulation(req, sum, null);
    }

    /**
     * 仿真结果落库。name 为空时自动生成；已保存过则直接返回原 planId（幂等）。
     */
    public String saveSimulation(MissionSimService.SimRequest req, MissionSimService.SimSummary sum, String name) {
        if (req == null || sum == null || req.missionWkt == null || req.missionWkt.isBlank()) return null;
        if (sum.planId != null && !sum.planId.isBlank()) return sum.planId;
        Geometry mission = coverage.read(req.missionWkt);
        double scale = areaScaleOf(mission);
        double missionArea = mission.getArea() * scale;
        double coverArea = missionArea * Math.max(0, Math.min(100, sum.coveragePercent)) / 100.0;
        int sceneNum = 0;
        for (SimResult s : sum.stripes) sceneNum += s.sceneNum;

        String planId = UUID.randomUUID().toString().replace("-", "");
        String finalName = (name == null || name.isBlank())
                ? "仿真任务 " + LocalDateTime.now(CST).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                : name.trim();
        if (finalName.length() > 120) finalName = finalName.substring(0, 120);
        List<String> notes = new ArrayList<>();
        if (sum.warnings != null) notes.addAll(sum.warnings);
        if (sum.optimizeLog != null) notes.addAll(sum.optimizeLog);
        String remark = String.join("；", notes);
        if (remark.length() > 1900) remark = remark.substring(0, 1900);

        jdbc.update("INSERT INTO vgs_plan_task(pt_id,pt_name,pt_mode,pt_mission_wkt,pt_start,pt_end," +
                        "pt_mission_area,pt_cover_area,pt_cover_percent,pt_stripe_num,pt_scene_num," +
                        "pt_status,pt_source,pt_creator,pt_remark,pt_sat_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                planId, finalName, sum.algorithm == null ? "sequential" : sum.algorithm, req.missionWkt,
                toTs(req.startMillis), toTs(req.endMillis),
                missionArea, coverArea, sum.coveragePercent, sum.stripes.size(), sceneNum,
                "SAVED", "sim", req.operator, remark,
                satJson(req.satellites == null ? new ArrayList<>() : req.satellites));

        int seq = 0;
        for (SimResult s : sum.stripes) {
            if (s.stripeWkt == null || s.stripeWkt.isBlank()) continue;
            jdbc.update("INSERT INTO vgs_plan_stripe(ps_id,pt_id,ps_seq,ps_sat,ps_sen,ps_start,ps_end," +
                            "ps_tilt,ps_geometry,ps_cover_area,ps_cover_percent,ps_scene_num,ps_kind,ps_selected) " +
                            "VALUES(?,?,?,?,?,?,?,?,st_geomfromtext(?,4326),?,?,?,?,?)",
                    UUID.randomUUID().toString().replace("-", ""), planId, ++seq,
                    s.satId, s.senId, toTs((long) s.startMillis), toTs((long) s.endMillis),
                    s.tilt, s.stripeWkt, s.area * scale, s.areaPercent, s.sceneNum, "pass", true);
        }
        sum.planId = planId;
        log.info("仿真任务已落库 {}：{} 条带，覆盖 {}%", planId, seq, String.format("%.2f", sum.coveragePercent));
        return planId;
    }

    /** 轻量 JSON：本工程未引入 jackson-databind，只序列化这一种固定结构 */
    private static String jq(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "") + "\"";
    }

    /** 把「选了哪些卫星 + 传感器配置」拍成一段 JSON，随任务头落库 */
    private String satJson(Collection<SensorConfig> sats) {
        StringBuilder sb = new StringBuilder("[");
        int i = 0;
        for (SensorConfig s : sats) {
            if (i++ > 0) sb.append(',');
            sb.append('{')
                    .append("\"satId\":").append(jq(s.satId)).append(',')
                    .append("\"satName\":").append(jq(s.satName)).append(',')
                    .append("\"satColor\":").append(jq(s.satColor)).append(',')
                    .append("\"senId\":").append(jq(s.senId)).append(',')
                    .append("\"senName\":").append(jq(s.senName)).append(',')
                    .append("\"senWidth\":").append(s.senWidth).append(',')
                    .append("\"senSceneLength\":").append(s.senSceneLength).append(',')
                    .append("\"senAngle\":").append(s.senAngle).append(',')
                    .append("\"senTilt\":").append(s.senTilt).append(',')
                    .append("\"senResolution\":").append(jq(s.senResolution)).append(',')
                    .append("\"senCxms\":").append(jq(s.senCxms)).append(',')
                    .append("\"senView\":").append(jq(s.senView)).append(',')
                    .append("\"maxtilt\":").append(s.maxtilt)
                    .append('}');
        }
        return sb.append(']').toString();
    }

    private static final Pattern SAT_FIELD = Pattern.compile(
            "\"([A-Za-z]+)\":(\"(?:\\\\.|[^\"\\\\])*\"|-?\\d+(?:\\.\\d+)?)");

    private List<Map<String, Object>> parseSatJson(String raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        Matcher obj = Pattern.compile("\\{[^{}]*\\}").matcher(raw);
        while (obj.find()) {
            Map<String, Object> m = new LinkedHashMap<>();
            Matcher f = SAT_FIELD.matcher(obj.group());
            while (f.find()) {
                String key = f.group(1), val = f.group(2);
                if (val.startsWith("\"")) {
                    m.put(key, val.substring(1, val.length() - 1)
                            .replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n"));
                } else {
                    m.put(key, Double.parseDouble(val));
                }
            }
            if (!m.isEmpty()) out.add(m);
        }
        return out;
    }

    /* ==================== 6. 任务管理读取 ==================== */

    public List<Map<String, Object>> listPlans(int limit) {
        String sql = "SELECT pt_id,pt_name,pt_mode,pt_source,pt_start,pt_end,pt_cover_percent,pt_cover_area," +
                "pt_stripe_num,pt_scene_num,pt_status,pt_creator,pt_created_at FROM vgs_plan_task " +
                "WHERE pt_status <> 'ARCHIVED' ORDER BY pt_created_at DESC LIMIT ?";
        return jdbc.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("planId", rs.getString("pt_id"));
            m.put("name", rs.getString("pt_name"));
            m.put("mode", rs.getString("pt_mode"));
            m.put("source", rs.getString("pt_source"));
            m.put("start", ms(rs.getTimestamp("pt_start")));
            m.put("end", ms(rs.getTimestamp("pt_end")));
            m.put("coverPercent", Math.round(rs.getDouble("pt_cover_percent") * 100) / 100.0);
            m.put("coverArea", rs.getDouble("pt_cover_area"));
            m.put("stripeNum", rs.getInt("pt_stripe_num"));
            m.put("sceneNum", rs.getInt("pt_scene_num"));
            m.put("status", rs.getString("pt_status"));
            m.put("creator", rs.getString("pt_creator"));
            m.put("createdAt", ms(rs.getTimestamp("pt_created_at")));
            return m;
        }, Math.max(1, Math.min(limit, 500)));
    }

    public Map<String, Object> getPlan(String planId) {
        List<Map<String, Object>> head = jdbc.query(
                "SELECT * FROM vgs_plan_task WHERE pt_id = ?", (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("planId", rs.getString("pt_id"));
                    m.put("name", rs.getString("pt_name"));
                    m.put("mode", rs.getString("pt_mode"));
                    m.put("source", rs.getString("pt_source"));
                    m.put("missionWkt", rs.getString("pt_mission_wkt"));
                    m.put("start", ms(rs.getTimestamp("pt_start")));
                    m.put("end", ms(rs.getTimestamp("pt_end")));
                    m.put("missionArea", rs.getDouble("pt_mission_area"));
                    m.put("coverArea", rs.getDouble("pt_cover_area"));
                    m.put("coverPercent", Math.round(rs.getDouble("pt_cover_percent") * 100) / 100.0);
                    m.put("stripeNum", rs.getInt("pt_stripe_num"));
                    m.put("sceneNum", rs.getInt("pt_scene_num"));
                    m.put("__satJson", rs.getString("pt_sat_json"));
                    m.put("remark", rs.getString("pt_remark"));
                    m.put("createdAt", ms(rs.getTimestamp("pt_created_at")));
                    return m;
                }, planId);
        if (head.isEmpty()) return null;
        Map<String, Object> m = head.get(0);
        // 明细里也带上卫星色，任务管理的光条与地图保持一致
        Map<String, String> colors = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        for (SensorConfig sc : stripCache.listSatellites()) {
            colors.put(sc.satId, SatColor.hex(sc.satColor, sc.satId));
            names.put(sc.satId, sc.satName);
        }
        List<Map<String, Object>> stripes = jdbc.query(
                "SELECT ps_seq,ps_sat,ps_sen,ps_start,ps_end,ps_tilt,st_astext(ps_geometry) AS wkt," +
                        "ps_cover_area,ps_cover_percent,ps_scene_num,ps_kind FROM vgs_plan_stripe " +
                        "WHERE pt_id = ? ORDER BY ps_seq", (rs, i) -> {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("seq", rs.getInt("ps_seq"));
                    s.put("satId", rs.getString("ps_sat"));
                    s.put("senId", rs.getString("ps_sen"));
                    s.put("startMillis", ms(rs.getTimestamp("ps_start")));
                    s.put("endMillis", ms(rs.getTimestamp("ps_end")));
                    s.put("tilt", rs.getDouble("ps_tilt"));
                    s.put("wkt", rs.getString("wkt"));
                    s.put("coverArea", rs.getDouble("ps_cover_area"));
                    s.put("coverPercent", rs.getDouble("ps_cover_percent"));
                    s.put("sceneNum", rs.getInt("ps_scene_num"));
                    s.put("kind", rs.getString("ps_kind"));
                    String sid = rs.getString("ps_sat");
                    s.put("satName", names.get(sid));
                    s.put("satColor", colors.getOrDefault(sid, "#5d84a4"));
                    return s;
                }, planId);
        m.put("stripes", stripes);
        Object satRaw = m.remove("__satJson");
        m.put("sats", parseSatJson(satRaw == null ? null : String.valueOf(satRaw)));
        return m;
    }

    public boolean deletePlan(String planId) {
        return jdbc.update("UPDATE vgs_plan_task SET pt_status='ARCHIVED', pt_updated_at=now() WHERE pt_id=?",
                planId) > 0;
    }

    /* ==================== 工具 ==================== */

    private OrbitPropagator propagator(SensorConfig sat) {
        String[] tle = sat.tleLines();
        return new OrbitPropagator(tle[0], tle[1], tle[2]);
    }

    private String stripe(SensorConfig sat, OrbitPropagator prop, long s, long e, double tilt) {
        return StripGeometry.stripeWkt(sat, prop, s, e, tilt, geoStep(sat));
    }

    /**
     * 条带几何采样步长（秒）。
     *
     * <p>原算法按一景 3.31 s 采样，一条 200 s 的过境只有七十来个点，够了；
     * 但按四至裁短后一条条带只剩十来秒，三四个采样点会把边缘画成生硬的四边形。
     * 所以细化到景长的 1/4，让裁出来的短条带也有平滑边缘。
     * 景数仍按 sen_scenelength 换算，不受采样密度影响。
     */
    private double geoStep(SensorConfig sat) {
        double base = sat.senSceneLength > 0 ? sat.senSceneLength : StripGeometry.DEFAULT_STEP_SECONDS;
        return Math.max(0.4, base / 4.0);
    }

    private double maxTiltOf(SensorConfig sat) {
        return sat.maxtilt > 0 ? sat.maxtilt
                : (sat.senTilt > 0 ? sat.senTilt : (sat.senAngle > 0 ? sat.senAngle : 5));
    }

    private int sceneNum(SensorConfig sat, long durMs) {
        double len = sat.senSceneLength > 0 ? sat.senSceneLength : 3.31;
        // sensenLength 在库里是分钟口径，缓存生成时被当秒用，这里统一按秒算
        double seconds = Math.max(1, len);
        return Math.max(1, (int) Math.ceil(durMs / 1000.0 / seconds));
    }

    /**
     * 平方度 → 平方米。JTS 按平面算面积，经纬度下单位是「平方度」，
     * 直接报给使用者没有意义。取任务区中心纬度按等距圆柱近似换算，误差在 1% 内，
     * 对规划这种量级够用（真要精确得走球面多边形面积）。
     */
    private double areaScaleOf(Geometry mission) {
        double lat = 0;
        try {
            lat = mission.getCentroid().getY();
        } catch (Exception ignored) {
        }
        double mPerDeg = 111_320.0;
        double cos = Math.cos(Math.toRadians(Math.max(-85, Math.min(85, lat))));
        return mPerDeg * mPerDeg * Math.max(0.01, cos);
    }

    private int countKind(List<Stripe> list, String kind) {
        int n = 0;
        for (Stripe s : list) if (kind.equals(s.kind) && s.selected) n++;
        return n;
    }

    private java.sql.Timestamp toTs(long ms) {
        return java.sql.Timestamp.valueOf(LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), CST));
    }

    private Long ms(java.sql.Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime().atZone(CST).toInstant().toEpochMilli();
    }

    private void pruneSessions() {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(e -> now - e.getValue().touched > SESSION_TTL_MS);
    }
}
