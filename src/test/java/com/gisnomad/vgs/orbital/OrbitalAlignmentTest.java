package com.gisnomad.vgs.orbital;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 与 Node 侧（isat.js + Cesium.js）基准数据对拍，验证 SGP4 与坐标变换迁移正确。
 * 基准由 scripts/gen-golden.js 和 scripts/gen-geo-golden.js 生成。
 */
class OrbitalAlignmentTest {

    private static final String L1 = "1 40715U 15032A   24323.57285999  .00001373  00000+0  16947-3 0  9999";
    private static final String L2 = "2 40715  97.7245 197.8121 0006536 135.1916 224.9827 14.84400228504475";

    /** SGP4 ECI 位置基准（km），来自 isat.js */
    private static final double[][] ECI_GOLDEN = {
        {-6664.335133, -2141.232016, 0.031602},
        {-6668.313249, -2078.676558, 448.382497},
        {-6406.408221, -1744.518956, 2204.273181},
        {-5482.738542, -1166.521077, 4178.816879},
        {2162.737229, 1614.007649, 6440.371339},
        {5079.854502, 963.184126, -4718.913672}
    };

    /** 经纬度大地高基准，来自 Cesium.js cartesianToCartographic */
    private static final double[][] GEO_GOLDEN = {
        {-66.51325294877115, 0.00026025622941995753, 621737.0923162625},
        {-67.26246680724496, 3.6954942975166922, 621118.5793673132},
        {-70.34596041896923, 18.47048665112617, 620009.9261176513},
        {-74.82087458043758, 36.872331694193335, 621212.1732907537},
        {124.88739376441575, 67.39035549369328, 622961.8738529503},
        {91.36993518106023, -42.56061993069891, 631661.2019899131}
    };

    private static final double[] MINUTES = {0, 1, 5, 10, 30, 60};

    @Test
    void sgp4MatchesNodeGolden() {
        OrbitPropagator prop = new OrbitPropagator(L1, L2);
        for (int i = 0; i < MINUTES.length; i++) {
            SatState st = prop.propagateMinutes(MINUTES[i]);
            double[] g = ECI_GOLDEN[i];
            // Node 基准为 km，Java 也 km。phoenix 与 satellite.js 浮点实现有 ~1.6m 微差，容差 3 米
            assertEquals(g[0], st.x, 0.003, "min=" + MINUTES[i] + " x");
            assertEquals(g[1], st.y, 0.003, "min=" + MINUTES[i] + " y");
            assertEquals(g[2], st.z, 0.003, "min=" + MINUTES[i] + " z");
        }
    }

    @Test
    void geodeticMatchesCesiumGolden() {
        OrbitPropagator prop = new OrbitPropagator(L1, L2);
        double epochJd = prop.getEpochJd();
        long epochMs = prop.getEpochMillis();
        for (int i = 0; i < MINUTES.length; i++) {
            SatState st = prop.propagateMinutes(MINUTES[i]);
            // Node 基准用 fromTotalDays(epochJd + minutes/1440)，保持同样精度
            double jd = epochJd + MINUTES[i] / 1440.0;
            GeoTransforms.Vec3 ecef = GeoTransforms.temeToEcefFromJd(st.x, st.y, st.z, jd, epochMs);
            GeoTransforms.Geodetic gd = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
            double[] g = GEO_GOLDEN[i];
            assertEquals(g[0], gd.lonDeg(), 0.01, "min=" + MINUTES[i] + " lon(deg)");
            assertEquals(g[1], gd.latDeg(), 0.01, "min=" + MINUTES[i] + " lat(deg)");
            assertEquals(g[2], gd.height, 2.0, "min=" + MINUTES[i] + " height(m)");
        }
    }
}
