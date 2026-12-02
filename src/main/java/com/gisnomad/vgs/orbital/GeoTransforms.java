package com.gisnomad.vgs.orbital;

/**
 * 大地坐标变换工具，从 Cesium.js 迁移（computeTemeToPseudoFixedMatrix / cartesianToCartographic）。
 *
 * <p>坐标系：
 * <ul>
 *   <li>ECI/TEME：SGP4 输出，惯性系，单位 km</li>
 *   <li>ECEF：地固系，单位 m（与 Cesium Cartesian3 一致）</li>
 *   <li>Geodetic：经度/纬度(rad)、大地高(m)，WGS84 椭球</li>
 * </ul>
 */
public final class GeoTransforms {

    // ---- WGS84 椭球 ----
    /** 长半轴, m */
    public static final double A = 6378137.0;
    /** 扁率倒数 */
    public static final double INV_FLATTENING = 298.257223563;
    /** 扁率 */
    public static final double F = 1.0 / INV_FLATTENING;
    /** 第一偏心率平方 */
    public static final double E2 = F * (2.0 - F);
    /** 短半轴, m */
    public static final double B = A * (1.0 - F);

    private static final double TWO_PI = 2.0 * Math.PI;
    private static final double DEG = 180.0 / Math.PI;

    // ---- Cesium IAU2006 地球自转参数 ----
    private static final double ERA_J2000_OFFSET = 6 * 3600 + 41 * 60 + 50.54841; // 秒
    private static final double ERA_RATE = 8640184.812866;
    private static final double ERA_ACCEL = 0.093104;
    private static final double ERA_JERK = -62e-7;
    private static final double DAYS_PER_JULIAN_CENTURY = 36525.0;
    private static final double TWO_PI_OVER_86400 = TWO_PI / 86400.0;
    private static final double EARTH_ROTATION_RATE = 72921158553e-15; // rad/s
    private static final double LOD_CORRECTION = 1.1772758384668e-19;

    private GeoTransforms() {}

    /** 三维向量（可变，避免高频 GC） */
    public static final class Vec3 {
        public double x, y, z;
        public Vec3() {}
        public Vec3(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        public void set(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        public double norm() { return Math.sqrt(x * x + y * y + z * z); }
        public Vec3 normalize() {
            double n = norm();
            if (n > 0) { x /= n; y /= n; z /= n; }
            return this;
        }
    }

    /** 大地坐标结果：经度、纬度（弧度）、大地高（m） */
    public static final class Geodetic {
        public final double longitude; // rad
        public final double latitude;  // rad
        public final double height;    // m
        public Geodetic(double longitude, double latitude, double height) {
            this.longitude = longitude;
            this.latitude = latitude;
            this.height = height;
        }
        public double lonDeg() { return longitude * DEG; }
        public double latDeg() { return latitude * DEG; }
        @Override public String toString() {
            return String.format("Geodetic{lon=%.6f°, lat=%.6f°, h=%.2f m}", lonDeg(), latDeg(), height);
        }
    }

    /**
     * 计算地球自转矩阵（TEME -> ECEF），即 Cesium computeTemeToPseudoFixedMatrix。
     * 返回 cos/sin(theta)，调用方按 ECEF = Rz(theta) * TEME 变换。
     *
     * @param unixMillis UTC 时间戳（毫秒）
     * @return [cos, sin]，theta 为地球自转角
     */
    public static double[] temeRotation(long unixMillis) {
        return temeRotationFromJd(OrbitPropagator.unixMillisToJd(unixMillis), unixMillis);
    }

    /** 直接以儒略日计算自转矩阵，避免 unixMillis 换算时的取整误差 */
    public static double[] temeRotationFromJd(double jd, long unixMillisForLeap) {
        // Cesium: o = e.addSeconds(-getTaiMinusUtc())。而 fromTotalDays(jd) 内部把 jd 当 UT1，
        // 存 TAI 时 secondsOfDay 会 +35s；addSeconds(-35) 又抵消。净效果：o 的 dayNumber/secondsOfDay
        // 就等于 jd 本身按 floor(jd) / frac(jd)*86400 拆分。故此处不再减闰秒。
        double julianDayNumber = Math.floor(jd);
        double secondsOfDay = (jd - julianDayNumber) * 86400.0;

        double j2000Offset = julianDayNumber - 2451545.0;
        // 与 sjzx_vgs 内嵌 Cesium 旧版一致：a>=43200 取 (c+0.5)，a<43200 取 (c-0.5)
        double t;
        if (secondsOfDay >= 43200) {
            t = (j2000Offset + 0.5) / DAYS_PER_JULIAN_CENTURY;
        } else {
            t = (j2000Offset - 0.5) / DAYS_PER_JULIAN_CENTURY;
        }
        double era = ERA_J2000_OFFSET + t * (ERA_RATE + t * (ERA_ACCEL + t * ERA_JERK));
        double theta = (era * TWO_PI_OVER_86400) % TWO_PI;
        double omega = EARTH_ROTATION_RATE + LOD_CORRECTION * (julianDayNumber - 2451545.5);
        // Cesium: v = (secondsOfDay + 43200) % 86400
        double v = (secondsOfDay + 86400.0 * 0.5) % 86400.0;
        theta = theta + omega * v;

        return new double[] { Math.cos(theta), Math.sin(theta) };
    }

    /** TAI-UTC 闰秒（匹配 sjzx_vgs 内嵌 Cesium 旧版闰秒表） */
    private static int leapSecondsAt(long unixMillis) {
        // 该 Cesium 版本闰秒表在 2024 年返回 35s（比现行 37s 少 2s）
        if (unixMillis >= 1483228800000L) return 35;
        if (unixMillis >= 1136073600000L) return 33; // 2006-2017
        if (unixMillis >= 915148800000L) return 32;  // 1999-2006
        return 0;
    }

    /**
     * TEME(ECI, km) -> ECEF(m)。Cesium: multiplyByPoint(modelMatrix, position) with scale=1000。
     * 注意 Cesium 矩阵列主序为 [cos,sin,0, -sin,cos,0, ...]，作用于向量得到 Rz 负向：
     * x' = cos*x + sin*y, y' = -sin*x + cos*y。
     */
    public static Vec3 temeToEcef(double xKm, double yKm, double zKm, long unixMillis) {
        return temeToEcefFromJd(xKm, yKm, zKm, OrbitPropagator.unixMillisToJd(unixMillis), unixMillis);
    }

    /** 直接以儒略日计算（避免 unixMillis 取整误差） */
    public static Vec3 temeToEcefFromJd(double xKm, double yKm, double zKm, double jd, long unixMillisForLeap) {
        double[] rs = temeRotationFromJd(jd, unixMillisForLeap);
        double c = rs[0], s = rs[1];
        double x = (c * xKm + s * yKm) * 1000.0;
        double y = (-s * xKm + c * yKm) * 1000.0;
        double z = zKm * 1000.0;
        return new Vec3(x, y, z);
    }

    /** 速度同样旋转（速度单位 km/s，输出保持 km/s） */
    public static Vec3 temeVelToEcef(double vxKm, double vyKm, double vzKm, long unixMillis) {
        double[] rs = temeRotation(unixMillis);
        double c = rs[0], s = rs[1];
        return new Vec3(c * vxKm + s * vyKm, -s * vxKm + c * vyKm, vzKm);
    }

    /**
     * ECEF(m) -> 大地坐标（WGS84 椭球）。等价于 Cesium cartesianToCartographic。
     * 用 Bowring 迭代法，精度达毫米级。
     */
    public static Geodetic ecefToGeodetic(double x, double y, double z) {
        double p = Math.sqrt(x * x + y * y);
        double lon = Math.atan2(y, x);
        if (p < 1e-12) {
            double lat = z >= 0 ? Math.PI / 2 : -Math.PI / 2;
            return new Geodetic(lon, lat, Math.abs(z) - B);
        }
        // Bowring 迭代
        double theta = Math.atan2(z * A, p * B);
        double sinT = Math.sin(theta), cosT = Math.cos(theta);
        double lat = Math.atan2(z + E2 * B * sinT * sinT * sinT,
                p - E2 * A * cosT * cosT * cosT);
        for (int i = 0; i < 5; i++) {
            double sinLat = Math.sin(lat);
            double n = A / Math.sqrt(1.0 - E2 * sinLat * sinLat);
            lat = Math.atan2(z + E2 * n * sinLat, p);
        }
        double sinLat = Math.sin(lat);
        double N = A / Math.sqrt(1.0 - E2 * sinLat * sinLat);
        double h = p / Math.cos(lat) - N;
        // 经度归一到 [-PI, PI]
        while (lon > Math.PI) lon -= TWO_PI;
        while (lon < -Math.PI) lon += TWO_PI;
        return new Geodetic(lon, lat, h);
    }

    /**
     * 绕任意单位轴旋转向量（Rodrigues 旋转公式，等价于 Cesium Quaternion.fromAxisAngle + applyQuaternion）。
     *
     * @param v 待旋转向量（原地修改）
     * @param axis 单位旋转轴
     * @param angle 旋转角（弧度）
     */
    public static void rotateAroundAxis(Vec3 v, Vec3 axis, double angle) {
        double c = Math.cos(angle), s = Math.sin(angle);
        double dot = v.x * axis.x + v.y * axis.y + v.z * axis.z;
        double cx = axis.y * v.z - axis.z * v.y;
        double cy = axis.z * v.x - axis.x * v.z;
        double cz = axis.x * v.y - axis.y * v.x;
        v.x = v.x * c + cx * s + axis.x * dot * (1.0 - c);
        v.y = v.y * c + cy * s + axis.y * dot * (1.0 - c);
        v.z = v.z * c + cz * s + axis.z * dot * (1.0 - c);
    }

    public static double toRadians(double degrees) { return degrees * Math.PI / 180.0; }
    public static double toDegrees(double radians) { return radians * DEG; }
}
