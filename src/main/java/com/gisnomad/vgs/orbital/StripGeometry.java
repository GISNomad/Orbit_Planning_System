package com.gisnomad.vgs.orbital;

import com.gisnomad.vgs.orbital.GeoTransforms.Geodetic;
import com.gisnomad.vgs.orbital.GeoTransforms.Vec3;
import com.gisnomad.vgs.orbital.model.SensorConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * 条带几何生成，从 featureSectionTask.js / csts2.js 迁移：
 * getStripeByTime + getTripeLeftRightPos + positionsToWKT。
 *
 * <p>算法：按时间步长采样卫星 ECEF 位置，以速度方向为轴、
 * 半视场角±侧摆角做旋转得到条带左右边缘，左正序+右逆序闭合为 POLYGON。
 */
public final class StripGeometry {

    /** 成像时间步长默认值, 秒（Node: stepseconds || 3.31） */
    public static final double DEFAULT_STEP_SECONDS = 3.31;

    private StripGeometry() {}

    /** 采样得到的一对左右边缘点（经纬度，度） */
    public static final class EdgePoint {
        public final double leftLon, leftLat;
        public final double rightLon, rightLat;
        public EdgePoint(double leftLon, double leftLat, double rightLon, double rightLat) {
            this.leftLon = leftLon; this.leftLat = leftLat;
            this.rightLon = rightLon; this.rightLat = rightLat;
        }
    }

    /**
     * 生成条带的左右边缘点序列。
     *
     * @param sat 卫星配置
     * @param prop 轨道传播器
     * @param startMillis 起始时刻 UTC 毫秒
     * @param endMillis 结束时刻 UTC 毫秒
     * @param tilt 侧摆角（度），正=右，负=左
     * @param stepSeconds 采样步长（秒），<=0 用传感器默认
     */
    public static List<EdgePoint> sampleEdges(SensorConfig sat, OrbitPropagator prop,
                                              long startMillis, long endMillis,
                                              double tilt, double stepSeconds) {
        double step = stepSeconds > 0 ? stepSeconds : (sat.senSceneLength > 0 ? sat.senSceneLength : DEFAULT_STEP_SECONDS);
        double allSeconds = (endMillis - startMillis) / 1000.0;
        List<EdgePoint> edges = new ArrayList<>();
        double tSec = 0;
        while (tSec <= allSeconds) {
            long t = startMillis + Math.round(tSec * 1000);
            SatState st = prop.propagateAt(t);
            edges.add(computeEdge(sat, st, t, tilt));
            tSec += step;
        }
        // 末点补齐
        if (tSec - step < allSeconds) {
            SatState st = prop.propagateAt(endMillis);
            edges.add(computeEdge(sat, st, endMillis, tilt));
        }
        return edges;
    }

    /** 计算单时刻的条带左右边缘（经纬度，度） */
    public static EdgePoint computeEdge(SensorConfig sat, SatState st, long unixMillis, double tilt) {
        Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, unixMillis);
        Vec3 vel = GeoTransforms.temeVelToEcef(st.vx, st.vy, st.vz, unixMillis);
        vel.normalize(); // axis = normalize(pos.vel)

        Geodetic sub = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
        double height = sub.height;
        // halfangle = atan(sen_width / height) * 180/PI / 2
        double halfangle = Math.atan(sat.senWidth / height) * 180.0 / Math.PI / 2.0;
        double leftdis = height * Math.tan(GeoTransforms.toRadians(halfangle + tilt));
        double rightdis = height * Math.tan(GeoTransforms.toRadians(halfangle - tilt));
        double lefttheta = leftdis / GeoTransforms.A;
        double righttheta = rightdis / GeoTransforms.A;

        // 绕速度轴旋转位置矢量
        Vec3 left = new Vec3(ecef.x, ecef.y, ecef.z);
        GeoTransforms.rotateAroundAxis(left, vel, -lefttheta);
        Vec3 right = new Vec3(ecef.x, ecef.y, ecef.z);
        GeoTransforms.rotateAroundAxis(right, vel, righttheta);

        Geodetic gl = GeoTransforms.ecefToGeodetic(left.x, left.y, left.z);
        Geodetic gr = GeoTransforms.ecefToGeodetic(right.x, right.y, right.z);
        return new EdgePoint(gl.lonDeg(), gl.latDeg(), gr.lonDeg(), gr.latDeg());
    }

    /**
     * Node csts2.getMaxTiltPositions：机会检测用的对称加宽条带。
     * 左右两侧都按 halfangle + extraTilt 展开，而不是侧摆偏移。
     */
    public static EdgePoint computeEdgeSymmetric(SensorConfig sat, SatState st, long unixMillis, double extraTilt) {
        Vec3 ecef = GeoTransforms.temeToEcef(st.x, st.y, st.z, unixMillis);
        Vec3 vel = GeoTransforms.temeVelToEcef(st.vx, st.vy, st.vz, unixMillis);
        vel.normalize();

        Geodetic sub = GeoTransforms.ecefToGeodetic(ecef.x, ecef.y, ecef.z);
        double height = sub.height;
        double halfangle = Math.atan(sat.senWidth / height) * 180.0 / Math.PI / 2.0;
        double theta = height * Math.tan(GeoTransforms.toRadians(halfangle + extraTilt)) / GeoTransforms.A;

        Vec3 left = new Vec3(ecef.x, ecef.y, ecef.z);
        GeoTransforms.rotateAroundAxis(left, vel, -theta);
        Vec3 right = new Vec3(ecef.x, ecef.y, ecef.z);
        GeoTransforms.rotateAroundAxis(right, vel, theta);

        Geodetic gl = GeoTransforms.ecefToGeodetic(left.x, left.y, left.z);
        Geodetic gr = GeoTransforms.ecefToGeodetic(right.x, right.y, right.z);
        return new EdgePoint(gl.lonDeg(), gl.latDeg(), gr.lonDeg(), gr.latDeg());
    }

    /** 对称加宽条带 WKT（供过轨机会检测，对应 Node csts2._getTimes） */
    public static String stripeWktSymmetric(SensorConfig sat, OrbitPropagator prop,
                                            long startMillis, long endMillis,
                                            double extraTilt, double stepSeconds) {
        double step = stepSeconds > 0 ? stepSeconds : (sat.senSceneLength > 0 ? sat.senSceneLength : DEFAULT_STEP_SECONDS);
        double allSeconds = (endMillis - startMillis) / 1000.0;
        List<EdgePoint> edges = new ArrayList<>();
        double tSec = 0;
        while (tSec <= allSeconds) {
            long t = startMillis + Math.round(tSec * 1000);
            SatState st = prop.propagateAt(t);
            edges.add(computeEdgeSymmetric(sat, st, t, extraTilt));
            tSec += step;
        }
        if (tSec - step < allSeconds) {
            SatState st = prop.propagateAt(endMillis);
            edges.add(computeEdgeSymmetric(sat, st, endMillis, extraTilt));
        }
        return toWkt(edges);
    }

    /** 左右边缘点序列 -> 闭合 POLYGON WKT（左正序 + 右逆序） */
    public static String toWkt(List<EdgePoint> edges) {
        if (edges == null || edges.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("POLYGON((");
        for (int i = 0; i < edges.size(); i++) {
            EdgePoint e = edges.get(i);
            if (i > 0) sb.append(',');
            sb.append(e.leftLon).append(' ').append(e.leftLat);
        }
        for (int i = edges.size() - 1; i >= 0; i--) {
            EdgePoint e = edges.get(i);
            sb.append(',').append(e.rightLon).append(' ').append(e.rightLat);
        }
        // 闭合
        EdgePoint first = edges.get(0);
        sb.append(',').append(first.leftLon).append(' ').append(first.leftLat);
        sb.append("))");
        return sb.toString();
    }

    /** 便捷：一步生成条带 WKT */
    public static String stripeWkt(SensorConfig sat, OrbitPropagator prop,
                                   long startMillis, long endMillis, double tilt, double stepSeconds) {
        return toWkt(sampleEdges(sat, prop, startMillis, endMillis, tilt, stepSeconds));
    }
}
