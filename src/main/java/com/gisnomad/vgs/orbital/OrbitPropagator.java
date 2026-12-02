package com.gisnomad.vgs.orbital;

import gov.sandia.phoenix.elements.tle.TLE;
import gov.sandia.phoenix.propagators.sgp4.SGP4;
import gov.sandia.phoenix.propagators.sgp4.WGS84$;
import scala.Some;

/**
 * SGP4 轨道传播器封装。
 *
 * <p>底层默认使用 {@link Satrec}（satellite.js 的 Java 移植，缓存根数版）：
 * 构造时一次性预计算全部根数，传播时纯数值迭代，实测约 0.66us/次，
 * 比 phoenix 实现（约 18us/次）快 28 倍。已与 Node 逐点对拍，ECI 完全一致。
 *
 * <p>深空轨道（周期>=225min）Satrec 不支持，自动回退 phoenix。
 * 两个实现共用 propagateMinutes / propagateAt 接口，调用方无感知。
 */
public final class OrbitPropagator {

    /** 儒略日 <-> Unix 毫秒 的换算常数 */
    public static final double JD_UNIX_EPOCH = 2440587.5;
    public static final double MS_PER_DAY = 86400000.0;
    public static final double MIN_PER_DAY = 1440.0;

    private final Satrec satrec;      // 主实现（近地）
    private final SGP4 phoenix;       // fallback（深空）
    private final TLE phoenixTle;     // 深空 TLE（取 no 用）
    private final boolean deepSpace;
    private final double epochJd;

    public OrbitPropagator(String line1, String line2) {
        this(null, line1, line2);
    }

    public OrbitPropagator(String name, String line1, String line2) {
        Satrec sr = null;
        SGP4 ph = null;
        TLE phTle = null;
        boolean deep;
        double epoch;
        try {
            sr = new Satrec(84, line1, line2);
            deep = false;
            epoch = sr.jdepoch();
        } catch (UnsupportedOperationException e) {
            // 深空轨道：回退 phoenix
            TLE tle = TLE.apply(new Some<>(name == null ? "" : name), line1, line2, WGS84$.MODULE$);
            ph = SGP4.apply(tle, SGP4.apply$default$2());
            phTle = tle;
            deep = true;
            epoch = tle.jdepoch();
            if (tle.error() != null && !tle.error().isEmpty()) {
                throw new IllegalArgumentException("TLE 解析失败: " + tle.error());
            }
        }
        this.satrec = sr;
        this.phoenix = ph;
        this.phoenixTle = phTle;
        this.deepSpace = deep;
        this.epochJd = epoch;
    }

    /** 底层是否为深空回退实现 */
    public boolean isDeepSpace() { return deepSpace; }

    /** TLE 历元儒略日 */
    public double getEpochJd() { return epochJd; }

    /** TLE 历元对应的 Unix 毫秒 */
    public long getEpochMillis() { return jdToUnixMillis(epochJd); }

    /**
     * 传播到距 epoch 指定分钟数时刻。
     *
     * @param minutesSinceEpoch 距历元分钟数
     * @return 该时刻 ECI(TEME) 状态，单位 km / km·s⁻¹
     */
    public SatState propagateMinutes(double minutesSinceEpoch) {
        if (!deepSpace) {
            double[] out = new double[6];
            satrec.propagate(minutesSinceEpoch, out);
            if (satrec.error != 0) {
                throw new IllegalStateException("SGP4 传播失败, error=" + satrec.error);
            }
            return new SatState(minutesSinceEpoch, out[0], out[1], out[2], out[3], out[4], out[5]);
        }
        double[] out = new double[9];
        String err = phoenix.sgp4(minutesSinceEpoch, out);
        if (err != null && !err.isEmpty()) {
            throw new IllegalStateException("SGP4 传播失败: " + err);
        }
        return new SatState(minutesSinceEpoch, out[0], out[1], out[2], out[3], out[4], out[5]);
    }

    /** 传播到指定 Unix 毫秒时刻 */
    public SatState propagateAt(long unixMillis) {
        double jd = unixMillisToJd(unixMillis);
        double minutes = (jd - epochJd) * MIN_PER_DAY;
        return propagateMinutes(minutes);
    }

    public static double unixMillisToJd(long unixMillis) {
        return unixMillis / MS_PER_DAY + JD_UNIX_EPOCH;
    }

    public static long jdToUnixMillis(double jd) {
        return Math.round((jd - JD_UNIX_EPOCH) * MS_PER_DAY);
    }

    /** 平均角速度（rad/min），可用于估算轨道周期 */
    public double getMeanMotion() {
        return deepSpace ? phoenixTle.no() : satrec.no();
    }
}
