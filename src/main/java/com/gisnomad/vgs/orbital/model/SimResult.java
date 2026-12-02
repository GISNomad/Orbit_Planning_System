package com.gisnomad.vgs.orbital.model;

/** 单条带仿真结果，对应 app.js 里的 row 对象 */
public class SimResult {
    public String satId;
    public String satName;
    public String senId;
    public String senName;
    public String senColor;
    public double startMillis;
    public double endMillis;
    public int orbitnum;
    public double tilt;
    public double maxTilt;
    public double area;       // 本条带覆盖面积(度^2)
    public double areaPercent;
    public double misArea;
    public int sceneNum;
    public double range;      // 成像时长(秒)
    public String stripeWkt;  // 条带几何

    public SimResult() {}
}
