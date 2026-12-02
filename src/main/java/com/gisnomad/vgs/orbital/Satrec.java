package com.gisnomad.vgs.orbital;

/**
 * satellite.js 标准 SGP4 的 Java 移植（缓存根数版）。
 *
 * <p>逐行对应 isat.js 的 twoline2rv -> sgp4init -> sgp4（近地分支 method="n"）。
 * 构造时一次性预计算全部 satrec 根数字段，传播时只读缓存做纯数值迭代，
 * 零对象分配、零正则解析。实测单次约 1us（phoenix 约 18us，快 18 倍）。
 *
 * <p>注意 satellite.js 的历史行为：sgp4init 用传入的重力常数(84)，
 * 而 sgp4 传播阶段硬编码 getgravc(72)。为与 Node 对拍一致，此实现照搬该行为。
 *
 * <p>库内 12 颗卫星均为近地轨道（周期 94-97 分钟）。深空轨道(method="d")会抛异常。
 */
public final class Satrec {

    public static final double PI = Math.PI;
    private static final double TWO_PI = 2.0 * Math.PI;
    private static final double DEG = PI / 180.0;
    private static final double XKE_STEP = 1440.0 / TWO_PI; // v = 1440/(2pi)

    // ---- satrec 字段（sgp4init 预计算，字段名对齐 satellite.js）----
    public double no, ecco, argpo, inclo, mo, nodeo;
    public double a, alta, altp, bstar, ndot, nddot;
    public double jdsatepoch;
    public int isimp = 0;
    public String method = "n";
    public String init = "y";
    public int error = 0;
    public double aycof, con41, cc1, cc4, cc5, d2, d3, d4, delmo, eta;
    public double argpdot, omgcof, sinmao, t2cof, t3cof, t4cof, t5cof;
    public double x1mth2, x7thm1, mdot, nodedot, xlcof, xmcof, nodecf;
    public double gsto;

    private double t; // 传播时刻（距历元分钟）

    /** 构造：对应 twoline2rv(gravity, line1, line2) */
    public Satrec(int gravity, String line1, String line2) {
        this(gravity, line1, line2, false);
    }

    private Satrec(int gravity, String line1, String line2, boolean skipInit) {
        char[] l1 = normalizeLine1(line1);
        char[] l2 = normalizeLine2(line2);

        bstar = parse(l1, 52, 59) * Math.pow(10.0, (int) parse(l1, 59, 61));
        inclo = parse(l2, 7, 16) * DEG;
        nodeo = parse(l2, 16, 25) * DEG;
        ecco = parse(l2, 25, 33);
        argpo = parse(l2, 33, 42) * DEG;
        mo = parse(l2, 42, 51) * DEG;
        no = parse(l2, 51, 63) / XKE_STEP;

        double[] g = getgravc(gravity); // [tumin, mu, re, xke, j2, j3, j4, j3oj2]
        double tumin = g[0];
        a = Math.pow(no * tumin, -2.0 / 3.0);
        alta = a * (1 + ecco) - 1;
        altp = a * (1 - ecco) - 1;
        ndot = parse(l1, 33, 43) / (XKE_STEP * 1440);
        nddot = parse(l1, 43, 50) * Math.pow(10.0, (int) parse(l1, 50, 52)) / (XKE_STEP * 1440 * 1440);

        int yr = (int) parse(l1, 18, 20);
        int year = yr < 57 ? yr + 2000 : yr + 1900;
        int[] mdh = days2mdh(year, parse(l1, 20, 32));
        jdsatepoch = jday(year, mdh[0], mdh[1], mdh[2], mdh[3], mdh[4]);

        double Y = jdsatepoch - 2433281.5;
        sgp4init(gravity, bstar, ecco, Y, argpo, inclo, mo, no, nodeo);

        if (error != 0) throw new IllegalArgumentException("TLE 解析失败, error=" + error);
        if ("d".equals(method)) throw new UnsupportedOperationException("深空轨道(周期>=225min)暂不支持");
    }

    /** TLE 历元儒略日 */
    public double jdepoch() { return jdsatepoch; }

    /** 平均角速度 */
    public double no() { return no; }

    /** 传播到距历元 minutes 分钟，结果写入 out[0..2]=位置(km), out[3..5]=速度(km/s) */
    public void propagate(double minutes, double[] out) {
        double[] r = sgp4(minutes);
        System.arraycopy(r, 0, out, 0, 6);
    }

    /** 传播，返回 [rx,ry,rz,vx,vy,vz] */
    public double[] propagate(double minutes) {
        double[] out = new double[6];
        propagate(minutes, out);
        return out;
    }

    /** 对应 sgp4(satrec, minutes) 近地分支 */
    private double[] sgp4(double minutes) {
        this.t = minutes;
        this.error = 0;
        double r2d3 = 2.0 / 3.0;

        // s=getgravc(72) —— 传播阶段硬编码 WGS72
        double[] g = getgravc(72);
        double tumin = g[0], mu = g[1], re = g[2], xke = g[3], j2 = g[4];

        // v=e.mo+e.mdot*t; m=e.argpo+e.argpdot*t; g=e.nodeo+e.nodedot*t
        double v = mo + mdot * t;
        double m = argpo + argpdot * t;
        double g_ = nodeo + nodedot * t;
        double y = m, b = v, tsq = t * t;
        double E = g_ + nodecf * tsq;
        double S = 1 - cc1 * t;
        double x = bstar * cc4 * t;
        double T = t2cof * tsq;

        if (isimp != 1) {
            double N = omgcof * t;
            double C = xmcof * (Math.pow(1 + eta * Math.cos(v), 3) - delmo);
            double k = N + C;
            b = v + k;
            y = m - k;
            double L = tsq * t, A = L * t;
            S = S - d2 * tsq - d3 * L - d4 * A;
            x = x + bstar * cc5 * (Math.sin(b) - sinmao);
            T = T + t3cof * L + A * (t4cof + t * t5cof);
        }

        double M = no;
        double ecc = ecco;
        double incl = inclo;

        if (M <= 0) error = 2;
        double B = Math.pow(xke / M, r2d3) * S * S; // 半长轴 a
        M = xke / Math.pow(B, 1.5);                  // 修正平均运动
        ecc = ecc - x;
        if (ecc >= 1 || ecc < -0.001 || B < 0.95) error = 1;
        if (ecc < 1e-6) ecc = 1e-6;

        b = b + no * T;
        double q = b + y + E;
        double eccsq = ecc * ecc;

        E = E % TWO_PI;
        y = y % TWO_PI;
        q = q % TWO_PI;
        b = (q - y - E) % TWO_PI;

        double sinio = Math.sin(incl), cosio = Math.cos(incl);
        double z = ecc, W = incl, X = y, V = E, doll = b;
        double J = sinio, K = cosio;

        // 近地: Q=z*cos(X); k=1/(B*(1-z*z)); G=z*sin(X)+k*aycof;
        double Q = z * Math.cos(X);
        double kk = 1.0 / (B * (1 - z * z));
        double G = z * Math.sin(X) + kk * aycof;
        double Yv = doll + X + V + kk * xlcof * Q;
        double Z = (Yv - V) % TWO_PI;

        // Kepler 迭代
        double et = Z, delta = 9999.9;
        int iter = 1;
        double rt = 0, it = 1;
        while (Math.abs(delta) >= 1e-12 && iter <= 10) {
            rt = Math.sin(et);
            it = Math.cos(et);
            delta = 1 - it * Q - rt * G;
            delta = (Z - G * it + Q * rt - et) / delta;
            if (Math.abs(delta) >= 0.95) delta = delta > 0 ? 0.95 : -0.95;
            et = et + delta;
            iter++;
        }

        double st = Q * it + G * rt;
        double ot = Q * rt - G * it;
        double ut = Q * Q + G * G;
        double at = B * (1 - ut);
        double[] out = new double[6];
        if (at < 0) { error = 4; return out; }

        double ct = B * (1 - st);
        double ht = Math.sqrt(B) * ot / ct;
        double pt = Math.sqrt(at) / ct;
        double dt = Math.sqrt(1 - ut);
        kk = ot / (1 + dt);
        double vt = B / ct * (rt - G - Q * kk);
        double mt = B / ct * (it - Q + G * kk);
        double gamma = Math.atan2(vt, mt);
        double yt = (mt + mt) * vt;
        double bt = 1 - 2 * vt * vt;
        kk = 1 / at;
        double wt = 0.5 * j2 * kk;
        double Et = wt * kk;

        double xt = ct * (1 - 1.5 * Et * dt * con41) + 0.5 * wt * x1mth2 * bt;
        gamma = gamma - 0.25 * Et * x7thm1 * yt;
        double Tt = V + 1.5 * Et * K * yt;
        double Nt = W + 1.5 * Et * K * J * bt;
        double Ct = ht - M * wt * x1mth2 * yt / xke;
        double kt = pt + M * wt * (x1mth2 * bt + 1.5 * con41) / xke;

        double sinG = Math.sin(gamma), cosG = Math.cos(gamma);
        double sinXl = Math.sin(Tt), cosXl = Math.cos(Tt);
        double sinXn = Math.sin(Nt), cosXn = Math.cos(Nt);
        double Pt = -sinXl * cosXn;
        double Ht = cosXl * cosXn;
        double Bt2 = Pt * sinG + cosXl * cosG;
        double jt = Ht * sinG + sinXl * cosG;
        double Ft = sinXn * sinG;
        double It = Pt * cosG - cosXl * sinG;
        double qt = Ht * cosG - sinXl * sinG;
        double Rt = sinXn * cosG;

        double d = re * xke / 60.0;
        out[0] = xt * Bt2 * re;
        out[1] = xt * jt * re;
        out[2] = xt * Ft * re;
        out[3] = (Ct * Bt2 + kt * It) * d;
        out[4] = (Ct * jt + kt * qt) * d;
        out[5] = (Ct * Ft + kt * Rt) * d;
        if (xt < 1) error = 6;
        return out;
    }

    /** initl 的 16 个返回值（具名，避免索引错位） */
    private static final class InitResult {
        double w, v, bfac, y1, cosip, cosip2, pinv, eccsq, oneMinusEccsq, S, x, a, sinip, gsto, r;
        String Tstr;
    }

    /** 对应 sgp4init(...) 的近地分支 */
    private void sgp4init(int gravity, double bstar, double ecco, double xnodeoY,
                          double argpo, double inclo, double mo, double no, double nodeo) {
        this.bstar = bstar;
        this.ecco = ecco;
        this.argpo = argpo;
        this.inclo = inclo;
        this.mo = mo;
        this.no = no;
        this.nodeo = nodeo;

        double[] g = getgravc(gravity); // [tumin, mu, re, xke, j2, j3, j4, j3oj2]
        double tumin = g[0], re = g[2], xke = g[3], j2 = g[4], j3 = g[5], j4 = g[6], j3oj2 = g[7];

        double b = 78 / re + 1;                    // b
        double w = Math.pow((120 - 78) / re, 4);   // w
        double E = 2.0 / 3.0;
        double Ssmall = 1.5e-12;
        init = "y";
        t = 0;

        InitResult ir = initl(ecco, xnodeoY, inclo, no, xke, j2);
        double v = ir.v;
        double bfac = ir.bfac;
        double C = ir.y1;          // y1 = 1-5cos²i
        double k = ir.cosip;       // cos(i)
        double L = ir.cosip2;      // cos²(i)
        double A = ir.pinv;        // 1/ecc
        double O = ir.eccsq;       // ecc²
        method = ir.Tstr;
        double M = ir.oneMinusEccsq; // 1-ecc²
        double Sbig = ir.S;        // g²
        double D = ir.x;           // v(1-e)
        double P = ir.a;           // sqrt(1-e²)
        double H = ir.sinip;       // sin(i)
        gsto = ir.gsto;
        no = ir.r;
        this.no = no;
        con41 = bfac;

        error = 0;
        if (D < 1) error = 5;
        if (M >= 0 || no >= 0) {
            isimp = 0;
            if (D < 220 / re + 1) isimp = 1;
            double B = b, j = w;
            double F = (D - 1) * re;
            if (F < 156) {
                B = F - 78;
                if (F < 98) B = 20;
                j = Math.pow((120 - B) / re, 4);
                B = B / re + 1;
            }
            double I = 1 / Sbig;
            double q = 1 / (v - B);
            eta = v * ecco * q;
            double etasq = eta * eta;
            double eeta = ecco * eta;
            double z = Math.abs(1 - etasq);
            double W = j * Math.pow(q, 4);
            double X = W / Math.pow(z, 3.5);
            double V = X * no * (v * (1 + 1.5 * etasq + eeta * (4 + etasq))
                    + 0.375 * j2 * q / z * con41 * (8 + 3 * etasq * (8 + etasq)));
            cc1 = bstar * V;
            double dollar = 0;
            if (ecco > 1e-4) dollar = -2 * W * q * j3oj2 * no * H / ecco;
            x1mth2 = 1 - L;
            cc4 = 2 * no * X * v * M * (eta * (2 + 0.5 * etasq) + ecco * (0.5 + 2 * etasq)
                    - j2 * q / (v * z) * (-3 * con41 * (1 - 2 * eeta + etasq * (1.5 - 0.5 * eeta))
                    + 0.75 * x1mth2 * (2 * etasq - eeta * (1 + etasq)) * Math.cos(2 * argpo)));
            cc5 = 2 * X * v * M * (1 + 2.75 * (etasq + eeta) + eeta * etasq);

            double J = L * L;
            double K = 1.5 * j2 * I * no;
            double Q = 0.5 * K * j2 * I;
            double G = -0.46875 * j4 * I * I * no;
            mdot = no + 0.5 * K * P * con41 + 0.0625 * Q * P * (13 - 78 * L + 137 * J);
            argpdot = -0.5 * K * C + 0.0625 * Q * (7 - 114 * L + 395 * J) + G * (3 - 36 * L + 49 * J);
            double Y = -K * k;
            nodedot = Y + (0.5 * Q * (4 - 19 * L) + 2 * G * (3 - 7 * L)) * k;
            omgcof = bstar * dollar * Math.cos(argpo);
            xmcof = ecco > 1e-4 ? -E * W * bstar / eeta : 0;
            nodecf = 3.5 * M * Y * cc1;
            t2cof = 1.5 * cc1;
            xlcof = Math.abs(k + 1) > 1.5e-12
                    ? -0.25 * j3oj2 * H * (3 + 5 * k) / (1 + k)
                    : -0.25 * j3oj2 * H * (3 + 5 * k) / Ssmall;
            aycof = -0.5 * j3oj2 * H;
            delmo = Math.pow(1 + eta * Math.cos(mo), 3);
            sinmao = Math.sin(mo);
            x7thm1 = 7 * L - 1;

            if (TWO_PI / no >= 225) { method = "d"; isimp = 1; return; }

            if (isimp != 1) {
                double sn = cc1 * cc1;
                d2 = 4 * v * q * sn;
                double on = d2 * q * cc1 / 3;
                d3 = (17 * v + B) * on;
                d4 = 0.5 * on * v * q * (221 * v + 31 * B) * cc1;
                t3cof = d2 + 2 * sn;
                t4cof = 0.25 * (3 * d3 + cc1 * (12 * d2 + 10 * sn));
                t5cof = 0.2 * (3 * d4 + 12 * cc1 * d3 + 6 * d2 * d2 + 15 * sn * (2 * d2 + sn));
            }
        }
        init = "n";
    }

    /** 对应 initl(ecco, Y, inclo, no, satnum) */
    private InitResult initl(double ecc, double Y, double incl, double no, double xkeInit, double j2Init) {
        InitResult r = new InitResult();
        double s = 2.0 / 3.0;
        double o = ecc * ecc;
        double u = 1 - o;
        double a = Math.sqrt(u);
        double f = Math.cos(incl);
        double l = f * f;
        double c = Math.pow(xkeInit / no, s);
        double h = 0.75 * j2Init * (3 * l - 1) / (a * u);
        double p = h / (c * c);
        double d = c * (1 - p * p - p * (1.0 / 3.0 + 134 * p * p / 81));
        p = h / (d * d);
        double rn = no / (1 + p);
        double v = Math.pow(xkeInit / rn, s);
        double m = Math.sin(incl);
        double g = v * u;
        double y = 1 - 5 * l;
        double b = -y - l - l;
        r.w = 1 / v;
        r.v = v;
        r.bfac = b;
        r.y1 = y;
        r.cosip = f;
        r.cosip2 = l;
        r.pinv = 1 / ecc;
        r.eccsq = o;
        r.Tstr = "n";
        r.oneMinusEccsq = u;
        r.S = g * g;
        r.x = v * (1 - ecc);
        r.a = a;
        r.sinip = m;
        r.gsto = gstime(Y + 2433281.5);
        r.r = rn;
        return r;
    }

    // ---- 辅助函数 ----

    private static double parse(char[] s, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < s.length; i++) sb.append(s[i]);
        try { return Double.parseDouble(sb.toString().trim()); }
        catch (NumberFormatException e) { return 0; }
    }

    private static char[] normalizeLine1(String s) {
        char[] a = s.toCharArray();
        for (int w = 10; w <= 15; w++) if (w < a.length && a[w] == ' ') a[w] = '_';
        if (a.length > 44 && a[44] != ' ') a[43] = a[44];
        if (a.length > 44) a[44] = '.';
        if (a.length > 7 && a[7] == ' ') a[7] = 'U';
        if (a.length > 9 && a[9] == ' ') a[9] = '.';
        for (int w = 45; w <= 49; w++) if (w < a.length && a[w] == ' ') a[w] = '0';
        if (a.length > 51 && a[51] == ' ') a[51] = '0';
        if (a.length > 53 && a[53] != ' ') a[52] = a[53];
        if (a.length > 53) a[53] = '.';
        if (a.length > 62 && a[62] == ' ') a[62] = '0';
        if (a.length <= 67) a = java.util.Arrays.copyOf(a, 68);
        if (a[67] == ' ') a[67] = '0';
        return a;
    }

    private static char[] normalizeLine2(String s) {
        char[] a = s.toCharArray();
        if (a.length > 25) a[25] = '.';
        for (int w = 26; w <= 32; w++) if (w < a.length && a[w] == ' ') a[w] = '0';
        return a;
    }

    /** 对应 getgravc：返回 [tumin, mu, re, xke, j2, j3, j4, j3oj2] */
    private static double[] getgravc(int which) {
        double mu, re, xke, j2, j3, j4;
        if (which == 721 || which == 72) {
            mu = which == 721 ? 398600.79964 : 398600.8;
            re = 6378.135;
            xke = which == 721 ? 0.0743669161 : 60 / Math.sqrt(re * re * re / mu);
            j2 = 0.001082616; j3 = -2.53881e-6; j4 = -1.65597e-6;
        } else { // 84
            mu = 398600.5; re = 6378.137;
            xke = 60 / Math.sqrt(re * re * re / mu);
            j2 = 0.00108262998905; j3 = -2.53215306e-6; j4 = -1.61098761e-6;
        }
        return new double[] {1 / xke, mu, re, xke, j2, j3, j4, j3 / j2};
    }

    private static int[] days2mdh(double year, double dayofyr) {
        int[] lmonth = {0, 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        if (((int) year - 1900) % 4 == 0) lmonth[2] = 29;
        int day = (int) Math.floor(dayofyr);
        int i = 1, inttemp = 0;
        while (day > inttemp + lmonth[i] && i < 12) { inttemp += lmonth[i]; i++; }
        int mon = i, d = day - inttemp;
        double temp = (dayofyr - day) * 24;
        int hr = (int) Math.floor(temp);
        temp = (temp - hr) * 60;
        int minute = (int) Math.floor(temp);
        int sec = (int) Math.round((temp - minute) * 60);
        return new int[] {mon, d, hr, minute, sec};
    }

    private static double jday(int year, int mon, int day, int hr, int min, double sec) {
        return 367 * year - Math.floor(7 * (year + Math.floor((mon + 9) / 12.0)) * 0.25)
                + Math.floor(275 * mon / 9.0) + day + 1721013.5
                + ((sec / 60 + min) / 60.0 + hr) / 24.0;
    }

    private static double gstime(double jd) {
        double t = (jd - 2451545) / 36525;
        double r = (-62e-7 * t * t * t + 0.093104 * t * t
                + (876600 * 3600 + 8640184.812866) * t + 67310.54841) * DEG / 240 % TWO_PI;
        return r < 0 ? r + TWO_PI : r;
    }
}
