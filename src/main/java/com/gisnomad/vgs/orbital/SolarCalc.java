package com.gisnomad.vgs.orbital;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 太阳方位角/高度角计算，从 featureSectionTask.js 的 calculateSolorAzEL 迁移。
 * 用于日照过滤（太阳高度角 > 0 才成像）。
 */
public final class SolarCalc {

    private static final double PI = Math.PI;
    /** 天文单位, km */
    private static final double AU = 1.49597870691E8;
    /** Node 原服务运行在东八区，getHours() 取本地时间，公式内 H=S-8 转 UTC */
    private static final ZoneOffset LOCAL_ZONE = ZoneOffset.ofHours(8);

    private SolarCalc() {}

    /** 太阳位置结果 */
    public static final class SolarPos {
        public final double elevation; // 高度角(度)
        public final double azimuth;   // 方位角(度)
        public final double distance;  // 日地距离(km)
        public final double declination; // 赤纬角(度)

        public SolarPos(double elevation, double azimuth, double distance, double declination) {
            this.elevation = elevation;
            this.azimuth = azimuth;
            this.distance = distance;
            this.declination = declination;
        }

        public boolean isDaylight() { return elevation > 0; }
    }

    /**
     * 计算太阳位置。
     *
     * @param lonDeg 星下点经度(度)
     * @param latRad 星下点纬度(弧度)
     * @param utcMillis UTC 时间戳(毫秒)
     */
    public static SolarPos calculate(double lonDeg, double latRad, long utcMillis) {
        LocalDateTime dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(utcMillis), LOCAL_ZONE);
        int Y = dt.getMonthValue();   // 月
        int R = dt.getDayOfMonth();   // 日
        int NF = dt.getYear();        // 年
        double JD = lonDeg;           // 经度(度)
        double WD = latRad;           // 纬度(弧度)
        double JF = 0;
        int S = dt.getHour();
        double F = dt.getMinute() + dt.getSecond() / 60.0;

        int A = NF % 4;
        double C = 32.8;
        if (Y <= 2) C = 30.6;
        if (A == 0 && Y > 2) C = 31.8;
        int G = (int) (30.6 * Y - C + 0.5) + R;
        double L = (JD + JF / 60.0) / 15.0;
        double H = S - 8 + F / 60.0;
        double N = G + (H - L) / 24.0;

        double N0 = 79.6764 + 0.2422 * (NF - 1985) - (int) ((NF - 1985) / 4);
        double t = N - N0;
        double theta = 2 * PI * t / 365.2422;

        double sintheta = Math.sin(theta);
        double sin2theta = Math.sin(theta * 2);
        double sin3theta = Math.sin(theta * 3);
        double costheta = Math.cos(theta);
        double cos2theta = Math.cos(theta * 2);
        double cos3theta = Math.cos(theta * 3);

        // 日地距离
        double ER = 1.000423 + 0.032359 * sintheta + 0.000086 * sin2theta
                - 0.008349 * costheta + 0.000115 * cos2theta;
        double Rdist = Math.sqrt(ER) * AU;
        // 太阳赤纬角
        double ED = 0.3723 + 23.2567 * sintheta + 0.1149 * sin2theta - 0.1712 * sin3theta
                - 0.758 * costheta + 0.3656 * cos2theta + 0.0201 * cos3theta;
        double Ed = ED * PI / 180.0;

        double Et = 0.0028 - 1.9857 * sintheta + 9.9059 * sin2theta - 7.0924 * costheta - 0.6882 * cos2theta;

        // 当地时间 / 真太阳时 / 太阳时角
        double Sd = S + (F - (120 - (JD + JF / 60.0)) * 4) / 60.0;
        double ST = Sd + Et / 60.0;
        double W = (ST - 12) * 15 * PI / 180.0;
        double w = (ST - 12) * 15;

        double sinh = Math.sin(Ed) * Math.sin(WD) + Math.cos(Ed) * Math.cos(WD) * Math.cos(W);
        double h0 = Math.asin(sinh);
        double Hdeg = Math.asin(sinh) * 180.0 / PI;

        double cosA = (Math.sin(h0) * Math.sin(WD) - Math.sin(Ed)) / (Math.cos(h0) * Math.cos(WD));
        double azimuth = Math.acos(cosA) * 180.0 / PI;
        if (w > 0) {
            azimuth = 180 + azimuth;
        } else {
            if (ST < 0) azimuth = 180 + azimuth;
            else azimuth = 180 - azimuth;
        }

        return new SolarPos(Hdeg, azimuth, Rdist, ED);
    }

    /** 便捷判断：给定星下点是否处于日照区 */
    public static boolean isDaylight(double lonDeg, double latRad, long utcMillis) {
        return calculate(lonDeg, latRad, utcMillis).isDaylight();
    }
}
