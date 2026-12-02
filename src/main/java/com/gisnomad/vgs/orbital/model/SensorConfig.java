package com.gisnomad.vgs.orbital.model;

/**
 * 卫星+传感器配置，对应 mps_satellite / mps_sensor 连接行。
 * 字段命名沿用 Node 服务，便于对照迁移。
 */
public class SensorConfig {
    public String satId;
    public String satName;
    public String satType;       // "1" 表示侧摆型（有 sen_angle/sen_view）
    public String satTle;        // 三行 TLE（含名称）
    /** 卫星显示色，库里 mps_satellite.sat_color，形如 "rgb(70, 8, 240)"；轨道线与条带都用它 */
    public String satColor;
    public String senId;
    public String senName;
    public String senCxms;       // 传感器成像模式
    public String senResolution; // 分辨率, m（库里 sen_resolution，可能是 "0.5"、"0.8m"）
    public double senWidth;      // 幅宽, m
    public double senSceneLength;// 成像时间步长, 秒（Node 里 sen_scenelength）
    public double senAngle;      // 最大侧摆角, 度
    public double senTilt;       // 库里登记的实际侧摆角(mps_sensor.sen_tilt)，区别于仿真允许值 maxtilt
    public String senView;       // "右" / "左"
    public double maxtilt;       // 仿真允许最大侧摆, 度（默认 7）
    public double maxAdjudgeTiltArea = 90;
    /** 轨道高度缓存（m），由 TLE 反推一次后复用，不参与序列化 */
    public transient double cachedAltitude;

    /**
     * 从 sat_tle 拆出三行。库里 sat_tle 通常只有 2 行（line1 + line2），
     * Node 约定：tle0=satId（名称），tle1=第一行，tle2=第二行。
     * 兼容 3 行（首行为名称）的情况。
     */
    public String[] tleLines() {
        String[] parts = satTle.trim().split("\\n+");
        String name, l1, l2;
        if (parts.length >= 3 && parts[0].trim().startsWith("1 ")) {
            // 2 行：line1, line2
            name = satId;
            l1 = parts[0].trim();
            l2 = parts[1].trim();
        } else if (parts.length >= 3) {
            // 3 行：name, line1, line2
            name = parts[0].trim();
            l1 = parts[1].trim();
            l2 = parts[2].trim();
        } else if (parts.length == 2) {
            name = satId;
            l1 = parts[0].trim();
            l2 = parts[1].trim();
        } else {
            name = satId;
            l1 = parts.length > 0 ? parts[0].trim() : "";
            l2 = parts.length > 1 ? parts[1].trim() : "";
        }
        return new String[] { name, l1, l2 };
    }
}
