package com.gisnomad.vgs.orbital;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Satrec（satellite.js Java 移植）与 Node isat.js 的直接对拍。
 *
 * <p>与 phoenix 实现不同，Satrec 是逐行移植，理论上与 Node 逐位一致。
 * 基准由 scripts/gen-golden.js 生成。同时验证缓存根数带来的性能优势。
 */
class SatrecAlignmentTest {

    private static final String L1 = "1 40715U 15032A   24323.57285999  .00001373  00000+0  16947-3 0  9999";
    private static final String L2 = "2 40715  97.7245 197.8121 0006536 135.1916 224.9827 14.84400228504475";

    /** Node isat.js 输出：8 个时刻的 ECI 位置(km)和速度(km/s) */
    private static final double[][] NODE_GOLDEN = {
        {0,      -6664.3351328391045, -2141.232015565345,     0.0316017779626746, -0.29911186409410484, 0.9685315486460162, 7.477749787660066},
        {1,      -6668.3132,          -2078.6766,             448.3825,            0.1666,               1.1159,             7.4620},
        {5,      -6406.4082,          -1744.5190,            2204.2732,            2.0040,               1.6532,             7.0882},
        {10,     -5482.7385,          -1166.5211,            4178.8169,            4.1000,               2.1664,             5.9598},
        {30,      2162.7372,           1614.0076,            6440.3713,            6.8094,               1.8011,            -2.7346},
        {60,      5079.8545,            963.1841,           -4718.9137,           -4.6504,              -2.2785,            -5.4822},
        {100.553,-6555.3453,          -1893.6795,            1550.1253,            1.3152,               1.4623,             7.2878},
        {500,    -4103.6412,           -540.9467,            5629.9394,            5.6588,               2.4749,             4.3468}
    };

    @Test
    void epochAndMeanMotionMatchNode() {
        Satrec s = new Satrec(84, L1, L2);
        assertEquals(2460633.07285999, s.jdepoch(), 2e-6, "jdsatepoch");
        assertEquals(0.06481055828132824, s.no(), 1e-12, "mean motion (rad/min)");
        assertEquals(0, s.error, "sgp4init error");
        assertEquals("n", s.method, "近地轨道应为 n");
    }

    @Test
    void propagateMatchesNodePointByPoint() {
        Satrec s = new Satrec(84, L1, L2);
        double[] out = new double[6];
        for (double[] g : NODE_GOLDEN) {
            s.propagate(g[0], out);
            // 首点用完整精度基准，其余用 4 位小数基准，容差 1e-3 km（1 米）
            assertEquals(g[1], out[0], 1e-3, "min=" + g[0] + " x");
            assertEquals(g[2], out[1], 1e-3, "min=" + g[0] + " y");
            assertEquals(g[3], out[2], 1e-3, "min=" + g[0] + " z");
            assertEquals(g[4], out[3], 1e-3, "min=" + g[0] + " vx");
            assertEquals(g[5], out[4], 1e-3, "min=" + g[0] + " vy");
            assertEquals(g[6], out[5], 1e-3, "min=" + g[0] + " vz");
        }
    }

    @Test
    void cachedRootElementsArePerformanceStable() {
        Satrec s = new Satrec(84, L1, L2);
        double[] out = new double[6];
        for (int i = 0; i < 20000; i++) s.propagate(i, out); // warmup
        int n = 100000;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) s.propagate(i, out);
        double usPerCall = (System.nanoTime() - t0) / 1000.0 / n;
        // 缓存根数版应 < 5us/次（phoenix 约 18us）。留足 CI 机器差异余量。
        assertTrue(usPerCall < 5.0, "传播过慢: " + String.format("%.2f", usPerCall) + "us/次");
    }
}
