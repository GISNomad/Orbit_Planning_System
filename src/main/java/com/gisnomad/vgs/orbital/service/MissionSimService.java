package com.gisnomad.vgs.orbital.service;

import com.gisnomad.vgs.orbital.*;
import com.gisnomad.vgs.orbital.CoverageEngine;
import com.gisnomad.vgs.orbital.model.SensorConfig;
import com.gisnomad.vgs.orbital.model.SimResult;
import com.vividsolutions.jts.geom.Geometry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 全覆盖仿真服务（迁移自 simulation/app.js + csts2.js），支持两种覆盖决策算法。
 *
 * <p>共同的几何层分两步：
 * <ol>
 *   <li><b>候选池</b>：逐日扫描每颗星的过境窗口（星下点对称加宽条带与任务区相交即算机会），
 *       每个机会在 [0, ±maxTilt] 上按 1° 扫描侧摆，保留增益最大的若干条作为候选条带。</li>
 *   <li><b>选择器</b>：从候选池里挑条带、扣除剩余区，直到覆盖完或当天无正增益。</li>
 * </ol>
 *
 * <p>选择器有两种，由 {@link SimRequest#algorithm} 选择，页面交给使用者决定：
 * <ul>
 *   <li>{@code sequential}（默认，原系统口径 / 顺序算法）：按过境时间先后逐次处理，
 *       每次只在该次过境里挑与剩余区相交面积最大的条带。行为可预测、时间严格递增。</li>
 *   <li>{@code greedy}（贪心算法）：每轮从<b>当天</b>全部候选里挑「与剩余区相交面积最大」的那条，
 *       不看当天内谁先谁后。</li>
 * </ul>
 *
 * <p><b>两者结果高度趋同，这是几何决定的，不是实现没做到位。</b>见 §18.6 的实测：
 * 候选池按天切分 → 贪心只有当天视野；当天内越早的机会面对的剩余区越大、条带相交面积也越大，
 * 于是「取当天最大」几乎总是等于「取当天最早」，两条路径收敛到同一组条带。
 * 真正能分叉的数学条件是「某次早机会的条带被后机会的条带完全包含」——
 * 部分重叠只会改变选择先后，不会减少条带数；完全包含要求两次过境近乎重合，真实轨道下罕见。
 * 若要让两者明显拉开，需要把贪心扩到跨天视野（见 §18.6 的待选方案），而不是靠调任务区形状。
 *
 * <p>两者共用同一候选池与条带几何，结果可直接横向对比。后续若要换 ILP / 蚁群，
 * 也只需要新增一个选择器，不动几何部分。
 *
 * <p><b>TODO(task-plan)：结果持久化待接入。</b>仿真结果目前只挂在内存任务记录上
 * （TaskService.tasks），进程重启即丢，也没有任务区几何与执行状态。等「任务规划」模块
 * 一起做时再落库（任务 + 任务区 + 条带明细三张表），作为「任务管理」模块的数据来源。
 * 这里只做标记，不实现。
 */
@Service
public class MissionSimService {

    private static final Logger log = LoggerFactory.getLogger(MissionSimService.class);
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    /** 过境机会采样步长(秒) */
    private static final double OPP_STEP_SEC = 20.0;
    /** 侧摆粗扫步长(度)：45° 也就 45 步/侧 */
    private static final double TILT_COARSE = 1.0;
    /** 每个机会保留的候选条带数 */
    private static final int TOP_K = 5;
    /** 连续多少个粗扫步长没交集就停止该方向 */
    private static final int MISS_LIMIT = 3;
    /** 时间窗精修步长(ms)：只影响景数与展示时长 */
    private static final long REFINE_STEP_MS = 1000L;
    /** 单次仿真最多推演天数（防止跑飞） */
    private static final int MAX_DAYS = 30;
    /** 判定「已覆盖完」的相对阈值 */
    private static final double DONE_EPS = 1e-7;
    /** 单条带最小增益（占任务区面积）：低于它的条带没有实际意义，直接收尾 */
    private static final double MIN_GAIN = 2e-4;
    /** greedy-ls 收尾补全最多追加的条带数 */
    private static final int FILL_MAX = 8;

    private final CoverageEngine coverage = new CoverageEngine();

    /** 仿真参数 */
    public static class SimRequest {
        public String missionWkt;   // 任务区 WKT
        public List<SensorConfig> satellites;
        public long startMillis;    // 仿真起始（缺省现在）
        public long endMillis;      // 仿真截止（<=0 表示 start+MAX_DAYS）
        public double misTilt = -1;  // 全局侧摆上限；<0 表示按每颗星的 maxtilt，0 表示只拍星下点
        public String startDay = "00:00:00";
        public String endDay = "23:59:59";
        public String requestId;
        /** 提交人，落库到任务头 pt_creator */
        public String operator;
        /** 覆盖决策算法：sequential（顺序，默认） / greedy（贪心） */
        public String algorithm = "sequential";
    }

    public interface ProgressCallback {
        void onDay(int day, double coveragePercent, int stripeNum);
    }

    /** 一个过境机会（连续命中段） */
    private static class Opportunity {
        long startMillis, endMillis;
        SensorConfig sat;
        OrbitPropagator prop;
        int seq;
    }

    /** 候选条带 */
    private static class Candidate {
        SensorConfig sat;
        OrbitPropagator prop;
        long startMillis, endMillis;
        double tilt;
        double maxTilt;
        Geometry geom;
        Geometry clipped;      // 与任务区相交的部分（展示用）
        double geomArea;
        int oppSeq;
        boolean used;
        double area;           // 本条被选中时的新增覆盖面积
        int sceneNum;
        double lsGain;         // 局部搜索临时用：对目标区域的相交面积
    }

    public static class SimSummary {
        /** 仿真完成后落库的任务ID（写库失败时为 null） */
        public String planId;
        public List<SimResult> stripes = new ArrayList<>();
        public int totalSceneNum = 0;
        public int totalStripeNum = 0;
        public double coveragePercent = 0;
        public String remainWkt = "";
        public boolean fullCovered = false;
        /** 实际使用的算法：sequential / greedy */
        public String algorithm = "sequential";
        /** 算法提示（同步轨道被跳过、无可用卫星等），前端直接展示 */
        public List<String> warnings = new ArrayList<>();
        /** 因轨道模型不适用而被跳过的卫星 */
        public List<Map<String, Object>> skippedSats = new ArrayList<>();
        /** 局部搜索的调整说明（合并/剔除了几条，覆盖率是否守住） */
        public List<String> optimizeLog = new ArrayList<>();
        /** 剩余未覆盖区域（内部用） */
        transient Geometry remain;
        /** 已选中的条带（内部用，局部搜索的输入） */
        transient List<Candidate> picked = new ArrayList<>();
    }

    public SimSummary simulate(SimRequest req) {
        return simulate(req, null);
    }

    public SimSummary simulate(SimRequest req, ProgressCallback callback) {
        Geometry mission = coverage.read(req.missionWkt);
        double missionArea = mission.getArea();
        SimSummary summary = new SimSummary();
        summary.algorithm = normalizeAlgorithm(req.algorithm);
        if (missionArea <= 0) {
            summary.coveragePercent = 100;
            summary.fullCovered = true;
            summary.remainWkt = mission.toString();
            return summary;
        }

        // 轨道类型预检：同步轨道星不适用「过境条带」模型，先摘出去并留痕
        List<SensorConfig> active = new ArrayList<>();
        for (SensorConfig sat : req.satellites) {
            OrbitKind.Info oi = OrbitKind.of(sat);
            if (oi.isSynchronous()) {
                summary.warnings.add(String.format(
                        "卫星 %s 为%s（周期 %s），星下点近乎静止，不适用过境条带覆盖模型，本次仿真已跳过；"
                                + "静止轨道的定点成像需按区域凝视单独建模。",
                        label(sat), oi.kindText(), oi.periodText()));
                Map<String, Object> sk = new LinkedHashMap<>();
                sk.put("satId", sat.satId);
                sk.put("satName", sat.satName);
                sk.put("reason", "synchronous");
                sk.put("periodMin", Math.round(oi.periodMin * 10) / 10.0);
                summary.skippedSats.add(sk);
                log.warn("跳过同步轨道卫星 {}（{}），周期 {} 分钟", sat.satId, sat.satName, oi.periodMin);
            } else {
                active.add(sat);
            }
        }
        if (active.isEmpty()) {
            summary.warnings.add("没有可用于过境条带仿真的卫星（所选卫星均为同步轨道），仿真未执行。");
            summary.remainWkt = mission.toString();
            summary.coveragePercent = 0;
            return summary;
        }

        long t0 = req.startMillis > 0 ? req.startMillis : System.currentTimeMillis();
        long hardEnd = req.endMillis > t0 ? req.endMillis : t0 + (long) MAX_DAYS * 86400_000L;
        int maxDays = (int) Math.min(MAX_DAYS, Math.max(1, (hardEnd - t0 + 86399_999L) / 86400_000L));
        // 按「自然日」推进，而不是从起始时刻滚动 24 小时：
        // 滚动推进会与自然日窗口取交集后，从第二天起每天只剩半天机会（如只扫到 11:55~23:59），
        // 前面半天永久丢失。第一天从 t0 截断，最后一天截到 hardEnd。
        long dayStart = startOfCstDay(t0);

        boolean greedy = "greedy".equals(summary.algorithm) || "greedy-ls".equals(summary.algorithm);
        boolean localSearch = "greedy-ls".equals(summary.algorithm);
        // 局部搜索要跨天换条带，所以候选池按天建、但累积保留
        List<Candidate> allPool = localSearch ? new ArrayList<>() : null;
        Geometry remain = mission;
        for (int day = 0; day < maxDays; day++, dayStart += 86400_000L) {
            long winStart = Math.max(dayStart, t0);
            long winEnd = Math.min(hardEnd, dayStart + 86400_000L - 1);
            if (winEnd <= winStart) break;
            List<Candidate> pool = buildDayCandidates(req, active, mission, winStart, winEnd, day);
            if (!pool.isEmpty()) {
                if (allPool != null) allPool.addAll(pool);
                if (summary.remain != null) remain = summary.remain;
                if (greedy) greedyPick(pool, mission, missionArea, summary, remain, callback, day);
                else sequentialPick(pool, mission, missionArea, summary, remain, callback, day);
            }
            remain = summary.remain != null ? summary.remain : remain;
            double covered = missionArea - remain.getArea();
            summary.coveragePercent = Math.max(0, Math.min(100, covered / missionArea * 100));

            log.info("第{}天[{}]：候选={}，累计条带={}，覆盖率={}%", day + 1, summary.algorithm, pool.size(),
                    summary.stripes.size(), String.format("%.2f", summary.coveragePercent));
            if (callback != null) callback.onDay(day + 1, summary.coveragePercent, summary.stripes.size());

            if (isDone(remain, missionArea)) {
                summary.fullCovered = true;
                summary.coveragePercent = 100;
                break;
            }
            if (winEnd >= hardEnd) break;
        }

        // 局部搜索：贪心解 → 补全最后零点几% → 合并冗余/碎带（合并已验证不降覆盖，所以 100% 会保持）
        if (localSearch && summary.picked.size() > 1) {
            fillRemainder(summary, allPool, mission, missionArea);
            optimize(summary, allPool, mission, missionArea);
        } else if (localSearch) {
            fillRemainder(summary, allPool, mission, missionArea);
        }

        if (summary.remain == null) summary.remain = remain;
        summary.remainWkt = summary.remain.toString();
        // 输出按成像时间排序，便于任务排程视图；贪心的「选择顺序」不对外暴露
        summary.stripes.sort(Comparator.comparingDouble(r -> r.startMillis));
        return summary;
    }

    private String normalizeAlgorithm(String algo) {
        if (algo == null) return "sequential";
        String a = algo.trim().toLowerCase().replace('_', '-');
        if ("greedy-ls".equals(a) || "ls".equals(a) || "local-search".equals(a)) return "greedy-ls";
        return "greedy".equals(a) || "ant".equals(a) ? "greedy" : "sequential";
    }

    private String label(SensorConfig sat) {
        String n = sat.satName != null && !sat.satName.isBlank() ? sat.satName : sat.satId;
        return n;
    }

    private boolean isDone(Geometry remain, double missionArea) {
        return remain == null || remain.isEmpty() || remain.getArea() <= Math.max(1e-12, missionArea * DONE_EPS);
    }

    /* ==================== 1. 候选池 ==================== */

    private List<Candidate> buildDayCandidates(SimRequest req, List<SensorConfig> sats, Geometry mission,
                                               long dayStart, long dayEnd, int day) {
        List<Candidate> out = new ArrayList<>();
        long[] win = parseDayWindow(req, dayStart);
        long from = Math.max(win[0], dayStart), to = Math.min(win[1], dayEnd);
        if (to <= from) {
            log.warn("day {} 窗口为空 from={} to={} win={}~{}", day, from, to, win[0], win[1]);
            return out;
        }

        for (SensorConfig sat : sats) {
            try {
                String[] tle = sat.tleLines();
                OrbitPropagator prop = new OrbitPropagator(tle[0], tle[1], tle[2]);
                double maxTilt = maxTiltOf(req, sat);
                if (maxTilt <= 0) continue;
                OrbitKind.Info oi = OrbitKind.of(sat);
                List<Opportunity> opps = scanOpportunities(sat, prop, mission, from, to, maxTilt, oi.altitudeKm);
                int seq = day * 10000;
                for (Opportunity o : opps) {
                    o.seq = seq++;
                    addCandidates(out, o, mission, maxTilt);
                }
            } catch (Exception e) {
                log.error("卫星 {} 过境机会计算失败: {}", sat.satId, e.getMessage());
            }
        }
        return out;
    }

    /** 单星当天与任务区相交的过境窗口 */
    private List<Opportunity> scanOpportunities(SensorConfig sat, OrbitPropagator prop, Geometry mission,
                                                long from, long to, double maxTilt, double altitudeKm) {
        List<Opportunity> list = new ArrayList<>();
        Long segStart = null;
        long stepMs = (long) (OPP_STEP_SEC * 1000);
        // 星下点预筛：侧摆再大也够不到任务区外的点，省掉 90% 的条带构造。
        // padding 必须按轨道高度算——中高轨同样的侧摆角能覆盖大得多的地心角。
        com.vividsolutions.jts.geom.Envelope env = mission.getEnvelopeInternal();
        double pad = OrbitKind.padDegrees(altitudeKm, maxTilt);
        for (long t = from; t <= to; t += stepMs) {
            SatState st = prop.propagateAt(t);
            GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, t);
            GeoTransforms.Geodetic sub = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
            boolean hit = false;
            double lon = sub.lonDeg(), lat = sub.latDeg();   // 注意 Geodetic.latitude 是弧度
            boolean near = lon >= env.getMinX() - pad && lon <= env.getMaxX() + pad
                    && lat >= env.getMinY() - pad && lat <= env.getMaxY() + pad;
            if (near && SolarCalc.isDaylight(lon, sub.latitude, t)) {
                // 对称加宽条带判机会：侧摆偏移条带会漏掉任务区边缘的小块
                String wkt = StripGeometry.stripeWktSymmetric(sat, prop, t, t + stepMs, maxTilt, sat.senSceneLength);
                hit = coverage.intersects(coverage.read(wkt), mission);
            }
            if (hit) {
                if (segStart == null) segStart = t;
            } else if (segStart != null) {
                list.add(opp(sat, prop, segStart, t));
                segStart = null;
            }
        }
        if (segStart != null) list.add(opp(sat, prop, segStart, to));
        return list;
    }

    private Opportunity opp(SensorConfig sat, OrbitPropagator prop, long s, long e) {
        Opportunity o = new Opportunity();
        o.sat = sat; o.prop = prop; o.startMillis = s; o.endMillis = e;
        return o;
    }

    /**
     * 对单个机会做侧摆扫描：0 → 两侧逐步加侧摆，连续 MISS_LIMIT 步没交集就停，
     * 命中的按面积排序取前 TOP_K（彼此至少差一个粗扫步长）。
     */
    private void addCandidates(List<Candidate> out, Opportunity opp, Geometry mission, double maxTilt) {
        List<double[]> hits = new ArrayList<>();   // {tilt, area}
        addHit(hits, opp, mission, 0);
        for (int dir = -1; dir <= 1; dir += 2) {
            int miss = 0;
            boolean found = false;
            for (double a = TILT_COARSE; a <= maxTilt + 1e-9; a += TILT_COARSE) {
                double tilt = dir * a;
                double gain = gainOf(opp, mission, tilt);
                if (gain > 0) {
                    hits.add(new double[] { tilt, gain });
                    found = true;
                    miss = 0;
                } else if (found) {
                    if (++miss >= MISS_LIMIT) break;
                } else if (a > maxTilt * 0.6) {
                    // 这一侧一直没交集，且已经扫过大半，直接放弃
                    break;
                }
            }
        }
        if (hits.isEmpty()) return;
        hits.sort((x, y) -> Double.compare(y[1], x[1]));
        int picked = 0;
        List<Double> chosen = new ArrayList<>();
        for (double[] h : hits) {
            if (picked >= TOP_K) break;
            boolean tooClose = false;
            for (double c : chosen) if (Math.abs(c - h[0]) < TILT_COARSE * 0.9) { tooClose = true; break; }
            if (tooClose) continue;
            Candidate c = new Candidate();
            c.sat = opp.sat;
            c.prop = opp.prop;
            c.startMillis = opp.startMillis;
            c.endMillis = opp.endMillis;
            c.tilt = h[0];
            c.oppSeq = opp.seq;
            c.maxTilt = maxTilt;
            c.geom = stripe(opp, h[0], opp.startMillis, opp.endMillis);
            c.geomArea = c.geom.getArea();
            out.add(c);
            chosen.add(h[0]);
            picked++;
        }
    }

    private void addHit(List<double[]> hits, Opportunity opp, Geometry mission, double tilt) {
        double g = gainOf(opp, mission, tilt);
        if (g > 0) hits.add(new double[] { tilt, g });
    }

    /* ==================== 2a. 顺序算法（原系统口径） ==================== */

    /**
     * 按过境时间先后逐次处理：每次只在该次过境内部挑「与剩余区相交面积最大」的条带，
     * 扣除后继续下一次过境。行为可预测、结果时间严格递增，符合任务排程的直观预期。
     *
     * <p>与贪心算法的产出高度一致（见类注释），差异只在「同一天内、两次过境条带互相包含」时出现。
     */
    private void sequentialPick(List<Candidate> pool, Geometry mission, double missionArea,
                                SimSummary summary, Geometry remainIn, ProgressCallback callback, int day) {
        Geometry remain = remainIn;
        List<Candidate> byTime = new ArrayList<>(pool);
        byTime.sort(Comparator.comparingLong((Candidate c) -> c.startMillis).thenComparingInt(c -> c.oppSeq));

        Set<Integer> handled = new HashSet<>();
        for (Candidate head : byTime) {
            if (isDone(remain, missionArea)) break;
            if (head.used || !handled.add(head.oppSeq)) continue;

            // 本次过境内部选最优侧摆条带
            Candidate best = null;
            double bestGain = 0;
            for (Candidate c : pool) {
                if (c.used || c.oppSeq != head.oppSeq) continue;
                Geometry inter = coverage.intersection(remain, c.geom);
                double g = inter == null || inter.isEmpty() ? 0 : inter.getArea();
                if (g > bestGain) { bestGain = g; best = c; }
            }
            if (best == null || bestGain <= Math.max(1e-12, missionArea * MIN_GAIN)) continue;

            for (Candidate c : pool) if (c.oppSeq == best.oppSeq) c.used = true;
            log.info("[sequential] 选中 {} tilt={}° 起始={} 增益={}%", best.sat.satId,
                    String.format("%.1f", best.tilt),
                    java.time.Instant.ofEpochMilli(best.startMillis).atZone(CST)
                            .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")),
                    String.format("%.2f", bestGain / missionArea * 100));
            remain = commitPick(best, bestGain, remain, mission, missionArea, summary, callback, day);
        }
    }

    /* ==================== 2b. 贪心算法 ==================== */

    private void greedyPick(List<Candidate> pool, Geometry mission, double missionArea,
                            SimSummary summary, Geometry remainIn, ProgressCallback callback, int day) {
        greedyPick(pool, mission, missionArea, summary, remainIn, callback, day, MIN_GAIN);
    }

    /**
     * @param minGainRatio 收尾门槛（占任务区面积）。常规两种算法用 {@link #MIN_GAIN}；
     *                     greedy-ls 传 0，允许把最后零点几个百分点的碎块也吃干净，
     *                     否则覆盖率永远停在 99.99%。
     */
    private void greedyPick(List<Candidate> pool, Geometry mission, double missionArea,
                            SimSummary summary, Geometry remainIn, ProgressCallback callback, int day,
                            double minGainRatio) {
        Geometry remain = remainIn;
        int guard = 0;
        while (guard++ < 2000) {
            Candidate best = null;
            double bestGain = 0;
            for (Candidate c : pool) {
                if (c.used) continue;
                Geometry inter = coverage.intersection(remain, c.geom);
                double g = inter == null || inter.isEmpty() ? 0 : inter.getArea();
                if (g > bestGain) { bestGain = g; best = c; }
            }
            if (best == null || bestGain <= Math.max(1e-12, missionArea * minGainRatio)) break;

            // 同一机会只出一条带：其余候选作废，避免同一次过境重复成像
            for (Candidate c : pool) if (c.oppSeq == best.oppSeq) c.used = true;
            log.info("[greedy] 选中 {} tilt={}° 起始={} 增益={}%", best.sat.satId,
                    String.format("%.1f", best.tilt),
                    java.time.Instant.ofEpochMilli(best.startMillis).atZone(CST)
                            .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")),
                    String.format("%.2f", bestGain / missionArea * 100));
            remain = commitPick(best, bestGain, remain, mission, missionArea, summary, callback, day);
            if (isDone(remain, missionArea)) break;
        }
    }

    /* ==================== 2c. 局部搜索（greedy-ls） ==================== */

    /**
     * 收尾补全：常规循环被 {@link #MIN_GAIN}（0.02%）卡住，覆盖率会停在 99.9x%。
     * 这里放开这个门槛，在剩余区上逐条找增益最大的候选，直到剩余区真正为 0 或配额用完。
     *
     * <p>只补最后那点碎块，最多 {@link #FILL_MAX} 条；每条都要真的缩小剩余区，否则立即收手，
     * 避免在几何精度边界上反复空转。
     */
    private void fillRemainder(SimSummary summary, List<Candidate> pool, Geometry mission, double missionArea) {
        if (pool == null || pool.isEmpty()) return;
        int added = 0;
        double startArea = summary.remain == null ? 0 : summary.remain.getArea();
        while (added < FILL_MAX) {
            Geometry remain = summary.remain;
            if (remain == null || remain.isEmpty() || isDone(remain, missionArea)) break;
            Candidate best = null;
            double bestGain = 0;
            for (Candidate c : pool) {
                if (c.used || c.geom == null) continue;
                if (!c.geom.getEnvelopeInternal().intersects(remain.getEnvelopeInternal())) continue;
                double g = gainOf(c, remain, c.tilt);
                if (g > bestGain) { bestGain = g; best = c; }
            }
            if (best == null || bestGain <= 1e-12) break;
            for (Candidate c : pool) if (c.oppSeq == best.oppSeq) c.used = true;
            double before = remain.getArea();
            summary.remain = commitPick(best, bestGain, remain, mission, missionArea, summary, null, 0);
            if (summary.remain == null || summary.remain.getArea() >= before - 1e-12) break;
            added++;
            if (isDone(summary.remain, missionArea)) {
                summary.fullCovered = true;
                summary.coveragePercent = 100;
                break;
            }
        }
        if (added > 0) {
            double endArea = summary.remain == null ? 0 : summary.remain.getArea();
            summary.optimizeLog.add(String.format(
                    "收尾补全：补 %d 条带，剩余面积 %s → %s（%.4f%% → %.4f%%）",
                    added, fmtArea(startArea), fmtArea(endArea),
                    missionArea > 0 ? startArea / missionArea * 100 : 0,
                    missionArea > 0 ? endArea / missionArea * 100 : 0));
            log.info("[greedy-ls] 收尾补全 {} 条，覆盖率 {}%", added,
                    String.format("%.4f", summary.coveragePercent));
        }
    }

    private String fmtArea(double m2) {
        if (m2 >= 1e6) return String.format("%.2f km²", m2 / 1e6);
        if (m2 >= 1e4) return String.format("%.2f 公顷", m2 / 1e4);
        return String.format("%.0f m²", m2);
    }

    /**
     * 在贪心解上做后处理优化。**只接受不降覆盖的改动**，覆盖率单调不降：
     *
     * <ol>
     *   <li><b>冗余剔除</b>：逐条试删，若删掉后并集覆盖面积不变（容差 DONE_EPS），说明这条带的
     *       贡献已被其他条带完全接管，剔除。</li>
     *   <li><b>碎带合并</b>：取贡献最小的若干条作为 tail，算出它们「独有」的区域
     *       （tail 并集 - 其余条带并集），再在候选池里找 1 条或 2 条能完整盖住该区域的组合来替换。
     *       成功就少 (tailSize - 替换条数) 条。</li>
     * </ol>
     *
     * <p>替换的判定条件是 ∪新 ⊇（∪旧 ∩ 任务区），所以不会为了减条带数而丢覆盖。
     * 与顺序/贪心两位算法不同，这里允许跨天换条带——剩余碎带往往散在好几天里，
     * 只在当天内做局部搜索没有优化空间。
     */
    private void optimize(SimSummary summary, List<Candidate> pool, Geometry mission, double missionArea) {
        List<Candidate> cur = new ArrayList<>(summary.picked);
        int before = cur.size();
        int round = 0;
        while (round++ < 5) {
            int n0 = cur.size();
            cur = dropRedundant(cur, mission, missionArea);
            cur = mergeTail(cur, pool, mission, missionArea);
            if (cur.size() >= n0) break;
        }
        int dropped = before - cur.size();
        if (dropped > 0) {
            rebuild(summary, cur, mission, missionArea);
            summary.optimizeLog.add(String.format(
                    "局部搜索：%d 条 → %d 条（省 %d 条），覆盖率 %.2f%% 保持不变",
                    before, cur.size(), dropped, summary.coveragePercent));
            log.info("[greedy-ls] {} 条 → {} 条，覆盖率 {}%", before, cur.size(),
                    String.format("%.2f", summary.coveragePercent));
        } else {
            summary.optimizeLog.add(String.format("局部搜索：未找到可合并的组合，条带数仍为 %d 条", before));
            log.info("[greedy-ls] 未找到可合并组合，保持 {} 条", before);
        }
    }

    /** 逐条试删：删掉后并集面积不变即为冗余 */
    private List<Candidate> dropRedundant(List<Candidate> list, Geometry mission, double missionArea) {
        List<Candidate> keep = new ArrayList<>(list);
        if (keep.size() < 2) return keep;
        keep.sort(Comparator.comparingDouble(c -> c.area));   // 贡献小的先试
        double tol = Math.max(1e-9, missionArea * DONE_EPS);
        Geometry uAll = unionWithin(keep, mission);
        if (uAll == null) return keep;
        double aAll = uAll.getArea();
        for (int i = 0; i < keep.size() && keep.size() > 1; ) {
            List<Candidate> rest = new ArrayList<>(keep);
            rest.remove(i);
            Geometry u = unionWithin(rest, mission);
            if (u != null && u.getArea() >= aAll - tol) {
                log.info("[greedy-ls] 剔除冗余条带 {} tilt={}°（覆盖由其他条带接管）",
                        keep.get(i).sat.satId, String.format("%.1f", keep.get(i).tilt));
                keep = rest;
            } else {
                i++;
            }
        }
        return keep;
    }

    /** 碎带合并：把贡献最小的 tail 换成更少的条带 */
    private List<Candidate> mergeTail(List<Candidate> list, List<Candidate> pool,
                                      Geometry mission, double missionArea) {
        if (list.size() < 3) return list;
        double tol = Math.max(1e-9, missionArea * DONE_EPS);
        List<Candidate> sorted = new ArrayList<>(list);
        sorted.sort(Comparator.comparingDouble(c -> c.area));
        int maxTail = Math.min(4, Math.max(2, sorted.size() / 3));
        for (int tailSize = maxTail; tailSize >= 2; tailSize--) {
            List<Candidate> tail = new ArrayList<>(sorted.subList(0, tailSize));
            List<Candidate> rest = new ArrayList<>(list);
            for (Candidate t : tail) rest.remove(t);
            if (rest.isEmpty()) continue;

            Geometry uTail = unionWithin(tail, mission);
            if (uTail == null) continue;
            Geometry uRest = unionWithin(rest, mission);
            Geometry need = uRest == null ? uTail : coverage.difference(uTail, uRest);
            if (need == null || need.isEmpty() || need.getArea() <= tol) continue;  // 纯冗余，交给 dropRedundant

            // 候选：与 need 强相关、且不与保留集合撞同一次过境的条带
            List<Candidate> cand = new ArrayList<>();
            for (Candidate c : pool) {
                if (c.geom == null || list.contains(c)) continue;
                if (!c.geom.getEnvelopeInternal().intersects(need.getEnvelopeInternal())) continue;
                if (oppTaken(rest, c)) continue;
                Geometry g = coverage.intersection(c.geom, need);
                if (g == null || g.isEmpty()) continue;
                double a = g.getArea();
                if (a <= tol) continue;
                c.lsGain = a;
                cand.add(c);
            }
            if (cand.isEmpty()) continue;
            cand.sort((x, y) -> Double.compare(y.lsGain, x.lsGain));
            int limit = Math.min(12, cand.size());

            // 先用 1 条试
            Candidate one = null;
            for (int i = 0; i < limit; i++) {
                if (covers(need, cand.get(i).geom, tol)) { one = cand.get(i); break; }
            }
            List<Candidate> repl = null;
            if (one != null && tailSize > 1) {
                repl = new ArrayList<>();
                repl.add(one);
            } else if (one == null) {
                // 再用 2 条试；tailSize 为 2 时必须真省一条才值得
                outer:
                for (int i = 0; i < limit; i++) {
                    Geometry left1 = coverage.difference(need, cand.get(i).geom);
                    if (left1 == null || left1.isEmpty()) continue;
                    for (int j = i + 1; j < limit; j++) {
                        Candidate c2 = cand.get(j);
                        if (c2.oppSeq == cand.get(i).oppSeq) continue;
                        if (covers(left1, c2.geom, tol)) {
                            repl = new ArrayList<>();
                            repl.add(cand.get(i));
                            repl.add(c2);
                            break outer;
                        }
                    }
                }
            }
            if (repl == null || repl.size() >= tailSize) continue;

            log.info("[greedy-ls] 合并 {} 条 → {} 条：{}", tailSize, repl.size(),
                    repl.stream().map(c -> c.sat.satId + "@" + String.format("%.1f", c.tilt) + "°")
                            .collect(java.util.stream.Collectors.joining(", ")));
            List<Candidate> next = new ArrayList<>(rest);
            next.addAll(repl);
            return next;
        }
        return list;
    }

    private boolean covers(Geometry target, Geometry g, double tol) {
        Geometry left = coverage.difference(target, g);
        return left == null || left.isEmpty() || left.getArea() <= tol;
    }

    private boolean oppTaken(List<Candidate> rest, Candidate c) {
        for (Candidate o : rest) if (o.oppSeq == c.oppSeq) return true;
        return false;
    }

    private Geometry unionWithin(List<Candidate> list, Geometry mission) {
        Geometry u = null;
        for (Candidate c : list) {
            if (c.geom == null) continue;
            Geometry g = coverage.intersection(c.geom, mission);
            if (g == null || g.isEmpty()) continue;
            u = u == null ? g : coverage.union(u, g);
        }
        return u;
    }

    /** 优化后重算条带明细：按时间顺序重新分配「新增覆盖」，保证 areaPercent 累加不超过 100% */
    private void rebuild(SimSummary summary, List<Candidate> chosen, Geometry mission, double missionArea) {
        List<Candidate> sorted = new ArrayList<>(chosen);
        sorted.sort(Comparator.comparingLong(c -> c.startMillis));
        Geometry remain = mission;
        summary.stripes.clear();
        summary.totalSceneNum = 0;
        summary.totalStripeNum = 0;
        for (Candidate c : sorted) {
            Geometry inter = coverage.intersection(remain, c.geom);
            c.clipped = inter;
            c.area = inter == null || inter.isEmpty() ? 0 : inter.getArea();
            SimResult r = toResult(c, missionArea, mission);
            summary.stripes.add(r);
            summary.totalStripeNum++;
            summary.totalSceneNum += r.sceneNum;
            remain = coverage.difference(remain, c.geom);
        }
        summary.picked = sorted;
        summary.remain = remain;
        summary.remainWkt = remain.toString();
        double pct = missionArea > 0 ? (missionArea - remain.getArea()) / missionArea * 100 : 100;
        summary.coveragePercent = Math.max(0, Math.min(100, pct));
        if (isDone(remain, missionArea)) {
            summary.fullCovered = true;
            summary.coveragePercent = 100;
        }
    }

    /**
     * 选定一条带后的统一收尾：侧摆精修 → 时间窗收紧 → 记账 → 从剩余区扣除。
     * 两种算法共用，保证除「选谁」之外的行为完全一致，便于横向对比。
     *
     * @param fallbackGain 选中时的相交面积，精修后若算出空几何用它兜底
     * @return 扣除后的剩余区
     */
    private Geometry commitPick(Candidate best, double fallbackGain, Geometry remain, Geometry mission,
                                double missionArea, SimSummary summary, ProgressCallback callback, int day) {
        // 选定这次过境后，再对着「当前剩余区」把侧摆精修到 0.1°
        refineTilt(best, remain, best.maxTilt, remain.getArea() / missionArea);
        Geometry inter = coverage.intersection(remain, best.geom);
        best.area = inter == null || inter.isEmpty() ? fallbackGain : inter.getArea();
        best.clipped = inter;
        refineTime(best, remain);

        SimResult r = toResult(best, missionArea, mission);
        summary.stripes.add(r);
        summary.totalStripeNum++;
        summary.totalSceneNum += r.sceneNum;
        summary.picked.add(best);

        Geometry next = coverage.difference(remain, best.geom);
        summary.remain = next;

        double pct = Math.max(0, Math.min(100, (missionArea - next.getArea()) / missionArea * 100));
        summary.coveragePercent = pct;
        if (callback != null) callback.onDay(day + 1, pct, summary.stripes.size());
        return next;
    }

    /**
     * 选定一次过境后，对着「当前剩余区」重新找侧摆：
     * 常规阶段在候选值 ±1.5° 内按 0.1° 精修；尾段（剩余 <15%）放开到全侧摆范围按 0.5° 扫，
     * 专门去啃边缘碎块。粗扫 1° 时边缘经常差一条缝，达标全靠这一步。
     */
    private void refineTilt(Candidate c, Geometry remain, double maxTilt, double remainRatio) {
        // 以「当前侧摆 × 当前剩余区」为基准重算，不复用上一次留下的 c.area
        double bestT = c.tilt, bestG = gainOf(c, remain, c.tilt);
        double span, step;
        if (remainRatio < 0.15) { span = maxTilt; step = 0.5; }
        else { span = 1.5; step = 0.1; }
        double lo = Math.max(-maxTilt, c.tilt - span), hi = Math.min(maxTilt, c.tilt + span);
        for (double t = lo; t <= hi + 1e-9; t += step) {
            double g = gainOf(c, remain, t);
            if (g > bestG) { bestG = g; bestT = t; }
        }
        if (Math.abs(bestT - c.tilt) > 1e-6) {
            c.tilt = Math.round(bestT * 10) / 10.0;
            c.geom = stripe(c, c.tilt, c.startMillis, c.endMillis);
        }
    }

    private double gainOf(Candidate c, Geometry remain, double tilt) {
        try {
            Geometry g = stripe(c, tilt, c.startMillis, c.endMillis);
            Geometry inter = coverage.intersection(g, remain);
            return inter == null || inter.isEmpty() ? 0 : inter.getArea();
        } catch (Exception e) {
            return 0;
        }
    }

    private Geometry stripe(Candidate c, double tilt, long s, long e) {
        double step = Math.max(0.5, Math.min(5.0, c.sat.senSceneLength > 0 ? c.sat.senSceneLength : 3.31));
        String wkt = StripGeometry.stripeWkt(c.sat, c.prop, s, e, tilt, step);
        return coverage.read(wkt);
    }

    /** 时间窗首尾收到真正与剩余区相交的位置，只影响景数与展示时长 */
    private void refineTime(Candidate c, Geometry remain) {
        long s = c.startMillis, e = c.endMillis;
        if (e - s <= REFINE_STEP_MS) return;
        long ns = s, ne = e;
        for (long t = s; t < e; t += REFINE_STEP_MS) {
            if (segmentHits(c, t, Math.min(t + REFINE_STEP_MS, e), remain)) { ns = t; break; }
        }
        for (long t = e; t > s; t -= REFINE_STEP_MS) {
            if (segmentHits(c, Math.max(t - REFINE_STEP_MS, s), t, remain)) { ne = t; break; }
        }
        if (ne > ns) { c.startMillis = ns; c.endMillis = ne; }
    }

    private boolean segmentHits(Candidate c, long s, long e, Geometry remain) {
        try {
            String wkt = StripGeometry.stripeWkt(c.sat, c.prop, s, e, c.tilt, c.sat.senSceneLength);
            return coverage.intersects(coverage.read(wkt), remain);
        } catch (Exception ex) {
            return false;
        }
    }

    /* ==================== 3. 工具 ==================== */

    private double maxTiltOf(SimRequest req, SensorConfig sat) {
        double own = sat.maxtilt > 0 ? sat.maxtilt
                : (sat.senTilt > 0 ? sat.senTilt : (sat.senAngle > 0 ? sat.senAngle : 5));
        if (req.misTilt < 0) return own;              // 未指定：按星自己的能力
        return Math.min(req.misTilt, own);            // 显式 0 就是只拍星下点
    }

    private double gainOf(Opportunity opp, Geometry mission, double tilt) {
        try {
            Geometry g = stripe(opp, tilt, opp.startMillis, opp.endMillis);
            Geometry inter = coverage.intersection(g, mission);
            return inter == null || inter.isEmpty() ? 0 : inter.getArea();
        } catch (Exception e) {
            return 0;
        }
    }

    private Geometry stripe(Opportunity opp, double tilt, long s, long e) {
        double step = Math.max(0.5, Math.min(5.0, opp.sat.senSceneLength > 0 ? opp.sat.senSceneLength : 3.31));
        String wkt = StripGeometry.stripeWkt(opp.sat, opp.prop, s, e, tilt, step);
        return coverage.read(wkt);
    }

    private SimResult toResult(Candidate c, double missionArea, Geometry mission) {
        SimResult r = new SimResult();
        r.satId = c.sat.satId;
        r.satName = c.sat.satName;
        r.senId = c.sat.senId;
        r.senName = c.sat.senName;
        r.startMillis = c.startMillis;
        r.endMillis = c.endMillis;
        r.tilt = Math.round(c.tilt * 1000) / 1000.0;
        r.maxTilt = Math.round(maxTiltOfCache(c.sat) * 10) / 10.0;
        r.area = c.area;
        r.misArea = missionArea;
        r.areaPercent = missionArea > 0 ? Math.round(c.area / missionArea * 10000) / 100.0 : 0;
        r.range = (c.endMillis - c.startMillis) / 1000.0;
        double sceneLen = c.sat.senSceneLength > 0 ? c.sat.senSceneLength : 3.31;
        r.sceneNum = Math.max(1, (int) Math.ceil(r.range / sceneLen));
        Geometry clipped = c.clipped != null && !c.clipped.isEmpty() ? c.clipped
                : coverage.intersection(c.geom, mission);
        r.stripeWkt = clipped != null && !clipped.isEmpty() ? clipped.toString() : c.geom.toString();
        return r;
    }

    private double maxTiltOfCache(SensorConfig sat) {
        return sat.maxtilt > 0 ? sat.maxtilt : (sat.senTilt > 0 ? sat.senTilt : (sat.senAngle > 0 ? sat.senAngle : 5));
    }

    private long[] parseDayWindow(SimRequest req, long dayStart) {
        LocalDate d = java.time.Instant.ofEpochMilli(dayStart).atZone(CST).toLocalDate();
        return new long[] { parseHms(d, req.startDay), parseHms(d, req.endDay) };
    }

    /** 该时刻所在 CST 自然日的 00:00:00 */
    private long startOfCstDay(long millis) {
        return java.time.Instant.ofEpochMilli(millis).atZone(CST).toLocalDate()
                .atStartOfDay(CST).toInstant().toEpochMilli();
    }

    private long parseHms(LocalDate d, String hms) {
        String[] p = (hms == null || hms.isBlank() ? "00:00:00" : hms).split(":");
        return d.atTime(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                p.length > 2 ? Integer.parseInt(p[2]) : 0).atZone(CST).toInstant().toEpochMilli();
    }
}
