package com.gisnomad.vgs.orbital;

/** 卫星在某一时刻的 ECI(TEME) 状态向量，单位 km / km·s⁻¹ */
public final class SatState {
    /** 距 TLE 历元的分钟数 */
    public final double minutesSinceEpoch;
    /** ECI 位置，km */
    public final double x, y, z;
    /** ECI 速度，km/s */
    public final double vx, vy, vz;

    public SatState(double minutesSinceEpoch,
                    double x, double y, double z,
                    double vx, double vy, double vz) {
        this.minutesSinceEpoch = minutesSinceEpoch;
        this.x = x;
        this.y = y;
        this.z = z;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
    }

    /** 位置矢量模长，km */
    public double positionNorm() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** 速度矢量模长，km/s */
    public double velocityNorm() {
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    @Override
    public String toString() {
        return String.format("SatState{min=%.4f, pos=[%.3f, %.3f, %.3f] km, vel=[%.5f, %.5f, %.5f] km/s}",
                minutesSinceEpoch, x, y, z, vx, vy, vz);
    }
}
