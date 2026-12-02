package com.gisnomad.vgs.orbital;

import com.gisnomad.vgs.orbital.model.SensorConfig;

/**
 * 轨道类型判定：从 TLE 第二行的平均运动（mean motion）反推周期与高度。
 *
 * <p>为什么需要它：全覆盖仿真的几何模型是「沿星下点轨迹左右加宽生成的条带」。
 * 这个模型对近地轨道成立，但对同步轨道（GEO / IGSO，周期约 1 个恒星日）会退化：
 * <ul>
 *   <li>星下点一天几乎不动，条带起止点几乎重合，几何退化成零长度多边形，面积趋近 0；</li>
 *   <li>过境扫描会判定「全天都在任务区附近」，整日连成一个机会，时间窗 24 小时，
 *       按 sen_scenelength 折算出来是几百景的假数据；</li>
 *   <li>静止轨道的侧摆覆盖是「定点成像」，靠改变指向去拍不同区域，
 *       与「过境条带拼接」是两套语义，不能混在一个算法里。</li>
 * </ul>
 * 因此仿真入口按此判定把同步轨道星隔离掉，给出明确警告，而不是让它产出垃圾条带。
 *
 * <p>近地/中轨星不受影响，仅用于过境预筛的 padding 估算（高度越高，侧摆可达范围越大）。
 */
public final class OrbitKind {

    public enum Kind {
        /** 近地轨道，周期 <= 225 分钟（SGP4 深空分支的分界） */
        LEO,
        /** 中高轨非同步 */
        MEO,
        /** 同步/近同步（GEO、IGSO、准同步漂移星） */
        SYNCHRONOUS,
        /** TLE 解析失败，按近地处理 */
        UNKNOWN
    }

    /** 同步带判定区间：0.90~1.10 rev/day，约合周期 21.8~26.7 小时 */
    private static final double SYNCH_MIN_REV = 0.90;
    private static final double SYNCH_MAX_REV = 1.10;
    /** 近地/深空分界周期（SGP4 约定 225 分钟） */
    private static final double LEO_MAX_PERIOD_MIN = 225.0;

    private static final double MU_KM3S2 = 398600.4418;
    private static final double R_EARTH_KM = 6378.137;

    private OrbitKind() {}

    public static final class Info {
        /** 平均运动, rev/day；解析失败为 NaN */
        public final double revPerDay;
        /** 轨道周期, 分钟 */
        public final double periodMin;
        /** 平均高度, km */
        public final double altitudeKm;
        public final Kind kind;

        Info(double revPerDay, double periodMin, double altitudeKm, Kind kind) {
            this.revPerDay = revPerDay;
            this.periodMin = periodMin;
            this.altitudeKm = altitudeKm;
            this.kind = kind;
        }

        public boolean isSynchronous() { return kind == Kind.SYNCHRONOUS; }

        /** 周期的人类可读形式，如 "94.6 min" / "23.9 h" */
        public String periodText() {
            if (!(periodMin > 0)) return "未知";
            return periodMin >= 180
                    ? String.format("%.1f h", periodMin / 60.0)
                    : String.format("%.0f min", periodMin);
        }

        public String kindText() {
            switch (kind) {
                case SYNCHRONOUS: return "同步轨道";
                case MEO: return "中高轨";
                case LEO: return "近地轨道";
                default: return "未知轨道";
            }
        }
    }

    public static Info of(SensorConfig sat) {
        if (sat == null) return unknown();
        String[] tle = sat.tleLines();
        return of(tle.length > 2 ? tle[2] : null);
    }

    /** @param line2 TLE 第二行 */
    public static Info of(String line2) {
        double rev = parseMeanMotion(line2);
        if (!(rev > 0)) return unknown();

        double periodMin = 1440.0 / rev;
        // a = (mu / n^2)^(1/3)，n 换成 rad/s
        double nRadPerSec = rev * 2.0 * Math.PI / 86400.0;
        double aKm = Math.cbrt(MU_KM3S2 / (nRadPerSec * nRadPerSec));
        double altKm = aKm - R_EARTH_KM;

        Kind kind;
        if (rev >= SYNCH_MIN_REV && rev <= SYNCH_MAX_REV) kind = Kind.SYNCHRONOUS;
        else if (periodMin <= LEO_MAX_PERIOD_MIN) kind = Kind.LEO;
        else kind = Kind.MEO;

        return new Info(rev, periodMin, altKm, kind);
    }

    /**
     * 侧摆可达范围（度）估算：用于过境扫描的星下点预筛。
     * 高度越高，同样的侧摆角能覆盖更大的地心角，pad 太小会漏掉真实机会。
     */
    public static double padDegrees(double altitudeKm, double maxTiltDeg) {
        double alt = altitudeKm > 0 ? altitudeKm : 500.0;
        double tilt = Math.min(60.0, Math.max(0.0, maxTiltDeg));
        double pad = alt * Math.tan(Math.toRadians(tilt)) / 111.0 + 0.5;
        return Math.max(1.2, Math.min(60.0, pad));
    }

    /** TLE 第二行第 53~63 列（1-based）的平均运动, rev/day */
    private static double parseMeanMotion(String line2) {
        if (line2 == null) return Double.NaN;
        String l = line2.trim();
        if (l.length() < 52) return Double.NaN;
        try {
            String s = l.substring(52, Math.min(63, l.length())).trim();
            return s.isEmpty() ? Double.NaN : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static Info unknown() {
        return new Info(Double.NaN, Double.NaN, Double.NaN, Kind.UNKNOWN);
    }
}
