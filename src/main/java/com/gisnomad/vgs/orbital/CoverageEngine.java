package com.gisnomad.vgs.orbital;

import com.vividsolutions.jts.geom.Geometry;
import com.vividsolutions.jts.geom.GeometryFactory;
import com.vividsolutions.jts.geom.LinearRing;
import com.vividsolutions.jts.geom.Polygon;
import com.vividsolutions.jts.io.WKTReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 覆盖分析引擎，从 calculateoverlap2.js / csts2.js 迁移，基于 JTS（与 Node jsts 同源）。
 * 负责：WKT 读写、相交判断、交集/差集面积、跨 180° 经线切分。
 *
 * <p>条带在大侧摆或高纬转弯时左右边缘会交叉，生成自相交（bowtie）多边形；
 * JTS 1.13 的 overlay 遇到这种几何会抛 TopologyException
 * （side location conflict / found non-noded intersection），直接让仿真任务 FAILED。
 * 这里统一做两件事：读入时把无效几何修复成有效；所有 overlay 加安全降级。
 */
public final class CoverageEngine {

    private static final Logger log = LoggerFactory.getLogger(CoverageEngine.class);
    private final WKTReader reader = new WKTReader();
    private final GeometryFactory factory = new GeometryFactory();

    public Geometry read(String wkt) {
        try {
            if (wkt != null && wkt.length() >= 3 && wkt.substring(0, 3).equalsIgnoreCase("010")) {
                // 老代码里 wkt 可能是 hex WKB，这里只处理 WKT；WKB 由上层转换
                throw new IllegalArgumentException("WKB 需先转 WKT");
            }
            // 源头修复：条带自相交在读入时就消解，避免后续每个 overlay 都踩同一个坑
            return makeValid(reader.read(wkt));
        } catch (Exception e) {
            throw new IllegalArgumentException("WKT 解析失败: " + wkt, e);
        }
    }

    /**
     * JTS 拓扑修复：有效几何原样返回；无效几何用 buffer(0) 消解自相交、重复点。
     * buffer(0) 会改变几何拓扑但面积基本不变，是本工程可用的标准修复手段。
     */
    public Geometry makeValid(Geometry g) {
        if (g == null || g.isEmpty()) return g;
        if (g.isValid()) return g;
        try {
            Geometry fixed = g.buffer(0);
            if (fixed != null && !fixed.isEmpty()) {
                log.debug("几何拓扑修复：{} → {}", g.getGeometryType(), fixed.getGeometryType());
                return fixed;
            }
        } catch (Exception e) {
            log.debug("几何拓扑修复失败，保留原几何：{}", e.getMessage());
        }
        return g;
    }

    /** 相交判断（含跨 180° 切分），单块异常不影响其它分块 */
    public boolean intersects(Geometry geometry, Geometry plot) {
        for (Geometry g : splitPolygon(geometry)) {
            try {
                if (makeValid(g).intersects(plot)) return true;
            } catch (Exception e) {
                log.debug("intersects 拓扑异常，跳过该分块：{}", e.getMessage());
            }
        }
        return false;
    }

    /** 交集面积 */
    public double intersectionArea(Geometry a, Geometry b) {
        Geometry g = intersection(a, b);
        return g == null ? 0 : g.getArea();
    }

    /** 交集几何（用于把条带裁剪到任务区内），带拓扑修复与降级 */
    public Geometry intersection(Geometry a, Geometry b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return null;
        try {
            return makeValid(a).intersection(makeValid(b));
        } catch (Exception e) {
            log.debug("intersection 拓扑异常，buffer(0) 重试：{}", e.getMessage());
            try {
                return a.buffer(0).intersection(b.buffer(0));
            } catch (Exception e2) {
                log.warn("intersection 重试仍失败，按无交集处理：{}", e2.getMessage());
                return null;
            }
        }
    }

    /** 差集（剩余区域），带拓扑修复与降级；彻底失败时退回原几何（宁可少扣也不丢整块） */
    public Geometry difference(Geometry a, Geometry b) {
        if (a == null || a.isEmpty()) return null;
        if (b == null || b.isEmpty()) return a;
        try {
            return makeValid(makeValid(a).difference(makeValid(b)));
        } catch (Exception e) {
            log.debug("difference 拓扑异常，buffer(0) 重试：{}", e.getMessage());
            try {
                return a.buffer(0).difference(b.buffer(0));
            } catch (Exception e2) {
                log.warn("difference 重试仍失败，保留差集前几何：{}", e2.getMessage());
                return a;
            }
        }
    }

    /** 并集，带拓扑修复与降级 */
    public Geometry union(Geometry a, Geometry b) {
        if (a == null || a.isEmpty()) return b;
        if (b == null || b.isEmpty()) return a;
        try {
            return makeValid(a).union(makeValid(b));
        } catch (Exception e) {
            log.debug("union 拓扑异常，buffer(0) 重试：{}", e.getMessage());
            try {
                return a.buffer(0).union(b.buffer(0));
            } catch (Exception e2) {
                log.warn("union 重试仍失败，保留左侧几何：{}", e2.getMessage());
                return a;
            }
        }
    }

    /**
     * 跨 180° 经线切分多边形（csts2.js splitPolygon）。
     * 经度跨度 > 180 时按符号跳变点切成两个多边形。
     */
    public Geometry[] splitPolygon(Geometry polygon) {
        double w = polygon.getEnvelopeInternal().getWidth();
        if (w <= 180) return new Geometry[] { polygon };
        if (!(polygon instanceof Polygon)) return new Geometry[] { polygon };

        com.vividsolutions.jts.geom.Coordinate[] pts = polygon.getCoordinates();
        java.util.List<Integer> splitIdx = new java.util.ArrayList<>();
        for (int i = 0; i < pts.length - 1; i++) {
            if (pts[i].x * pts[i + 1].x < 0 && Math.abs(pts[i].x - pts[i + 1].x) > 180) {
                splitIdx.add(i);
            }
        }
        if (splitIdx.size() < 2) return new Geometry[] { polygon };

        int i1 = splitIdx.get(0), i2 = splitIdx.get(1);
        java.util.List<com.vividsolutions.jts.geom.Coordinate> p1List = new java.util.ArrayList<>();
        for (int i = i1 + 1; i <= i2 && i < pts.length; i++) p1List.add(pts[i]);
        java.util.List<com.vividsolutions.jts.geom.Coordinate> p2List = new java.util.ArrayList<>();
        for (int i = i2 + 1; i < pts.length; i++) p2List.add(pts[i]);
        for (int i = 0; i <= i1; i++) p2List.add(pts[i]);

        Geometry[] result = new Geometry[2];
        result[0] = toPolygon(p1List);
        result[1] = toPolygon(p2List);
        return result;
    }

    private Geometry toPolygon(java.util.List<com.vividsolutions.jts.geom.Coordinate> list) {
        if (list.isEmpty()) return factory.createPolygon(new com.vividsolutions.jts.geom.Coordinate[0]);
        if (!list.get(0).equals2D(list.get(list.size() - 1))) {
            list.add(list.get(0));
        }
        // JTS LinearRing 要求点数 >=4（闭合后首尾同点）
        if (list.size() < 4) return factory.createPolygon(new com.vividsolutions.jts.geom.Coordinate[0]);
        LinearRing ring = factory.createLinearRing(list.toArray(new com.vividsolutions.jts.geom.Coordinate[0]));
        return factory.createPolygon(ring, null);
    }
}
