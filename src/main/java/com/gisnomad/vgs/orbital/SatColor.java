package com.gisnomad.vgs.orbital;

/**
 * 卫星显示色的解析与归一。
 *
 * <p>库里 {@code mps_satellite.sat_color} 存的是 {@code "rgb(70, 8, 240)"} 这种 CSS 字面量，
 * 少数记录可能写成 {@code "#4608f0"} 或 {@code "70,8,240"}。这里统一解析成
 * {@code int[]{r,g,b}}，前端与 CZML 都从同一处取色，避免轨道线和条带颜色对不上。
 */
public final class SatColor {

    private SatColor() {}

    /** 兜底色：按 id 散列，保证同一颗星每次都是同一个颜色 */
    private static final String[] FALLBACK = {
            "#00d4ff", "#ffb020", "#5dcaa5", "#ff6b9d", "#ae7cff", "#ffe066"
    };

    /** 解析成 {@code #rrggbb}；解析不出来退化到按 id 散列取色 */
    public static String hex(String css, String seed) {
        int[] c = rgb(css);
        if (c == null) {
            int h = Math.abs((seed == null ? "" : seed).hashCode());
            return FALLBACK[h % FALLBACK.length];
        }
        return String.format("#%02x%02x%02x", c[0], c[1], c[2]);
    }

    /** 解析成 {@code int[]{r,g,b}}，失败返回 null */
    public static int[] rgb(String css) {
        if (css == null || css.isBlank()) return null;
        String s = css.trim();
        try {
            if (s.startsWith("#")) {
                String h = s.substring(1);
                if (h.length() == 3) {
                    h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
                }
                if (h.length() < 6) return null;
                return new int[] {
                        Integer.parseInt(h.substring(0, 2), 16),
                        Integer.parseInt(h.substring(2, 4), 16),
                        Integer.parseInt(h.substring(4, 6), 16)
                };
            }
            // rgb(...) / rgba(...) / "r,g,b"
            int l = s.indexOf('('), r = s.lastIndexOf(')');
            String body = (l >= 0 && r > l) ? s.substring(l + 1, r) : s;
            String[] parts = body.split(",");
            if (parts.length < 3) return null;
            return new int[] {
                    clamp(parse(parts[0])), clamp(parse(parts[1])), clamp(parse(parts[2]))
            };
        } catch (Exception e) {
            return null;
        }
    }

    private static int parse(String v) {
        return (int) Math.round(Double.parseDouble(v.trim()));
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** 亮度补偿：库里有些颜色（深蓝、深绿）压在地球暗面上几乎看不见，提一档再上色 */
    public static int[] lift(int[] c, double minLuma) {
        if (c == null) return new int[] {140, 170, 200};
        double luma = 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2];
        if (luma >= minLuma) return c;
        double k = minLuma / Math.max(1, luma);
        return new int[] {
                clamp((int) Math.round(c[0] * k)),
                clamp((int) Math.round(c[1] * k)),
                clamp((int) Math.round(c[2] * k))
        };
    }

    /** CZML 用的 rgba 数组 */
    public static int[] rgba(String css, String seed, int alpha) {
        int[] c = rgb(css);
        if (c == null) {
            // 散列兜底同 hex()
            String h = hex(null, seed).substring(1);
            c = new int[] {
                    Integer.parseInt(h.substring(0, 2), 16),
                    Integer.parseInt(h.substring(2, 4), 16),
                    Integer.parseInt(h.substring(4, 6), 16)
            };
        }
        c = lift(c, 90);
        return new int[] {c[0], c[1], c[2], alpha};
    }
}
