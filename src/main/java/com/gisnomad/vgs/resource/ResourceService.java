package com.gisnomad.vgs.resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 资源管理服务：卫星 / 传感器 / 地面站的增删改查，沿用旧系统 mps_* 表。
 *
 * <p>工程没有 jackson-databind，写操作统一用 Map 承接前端 JSON（Spring 自带 jackson-core 的
 * Map 转换走 ParameterHandler，这里 Controller 用 @RequestBody Map 接）。返回也用 LinkedHashMap，
 * 保持字段顺序稳定，前端表单好读。
 */
@Service
public class ResourceService {
    private static final Logger log = LoggerFactory.getLogger(ResourceService.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 旧系统 TLE 拉取端点 */
    private static final String TLE_URL = "https://tle.ivanstanojevic.me/api/tle/";

    private final JdbcTemplate jdbc;

    public ResourceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private String s(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v == null ? null : String.valueOf(v);
    }

    private String uid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> list = jdbc.queryForList(sql, args);
        return list.isEmpty() ? null : list.get(0);
    }

    private Object val(String v) {
        return v == null || v.isEmpty() ? null : v;
    }

    private Object num(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try { return Double.valueOf(v.trim()); } catch (NumberFormatException e) { return null; }
    }

    private Object integer(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try { return Integer.valueOf(v.trim()); } catch (NumberFormatException e) { return null; }
    }

    private Object ts(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        String t = v.trim().replace('T', ' ');
        if (t.length() == 10) t += " 00:00:00";
        try { return Timestamp.valueOf(t); } catch (Exception e) { return null; }
    }

    /* ==================== 卫星 ==================== */

    /** 卫星列表（含传感器摘要、分组、TLE 行数），可按关键字/类型/分组过滤 */
    public List<Map<String, Object>> listSatellites(String kw, String type, String group) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, sat_id, sat_name, sat_name_en, sat_color, sat_date, sat_group, sat_owner, " +
                "noradcatid, type, sat_rectype, sat_worktime, sat_datatransferspeed, sat_height, " +
                "description, sort, isdel, length(sat_tle) tle_len, sat_tle " +
                "FROM mps_satellite WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (kw != null && !kw.isBlank()) {
            sql.append("AND (lower(sat_id) LIKE ? OR lower(sat_name) LIKE ? OR lower(coalesce(sat_name_en,'')) LIKE ? OR noradcatid LIKE ?) ");
            String k = "%" + kw.toLowerCase() + "%";
            args.add(k); args.add(k); args.add(k); args.add(k);
        }
        if (type != null && !type.isBlank()) { sql.append("AND type = ? "); args.add(type); }
        if (group != null && !group.isBlank()) { sql.append("AND sat_group = ? "); args.add(group); }
        sql.append("ORDER BY sort NULLS LAST, sat_id");
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        for (Map<String, Object> r : rows) {
            List<Map<String, Object>> sens = jdbc.queryForList(
                    "SELECT sen_id, sen_name, sen_cxms, sen_width, sen_tilt, sen_resolution " +
                    "FROM mps_sensor WHERE satellite_id = ? AND (isdel IS NULL OR isdel <> '1') ORDER BY sen_id",
                    r.get("id"));
            r.put("sensors", sens);
            r.put("sensorNum", sens.size());
        }
        return rows;
    }

    /** 全部卫星分组（下拉选项） */
    public List<String> groups() {
        return jdbc.queryForList(
                "SELECT DISTINCT sat_group FROM mps_satellite WHERE sat_group IS NOT NULL AND sat_group <> '' ORDER BY sat_group",
                String.class);
    }

    /** 卫星详情：卫星本身 + 传感器列表 */
    public Map<String, Object> satelliteDetail(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM mps_satellite WHERE id = ?", id);
        if (rows.isEmpty()) return null;
        Map<String, Object> sat = new LinkedHashMap<>(rows.get(0));
        List<Map<String, Object>> sens = jdbc.queryForList(
                "SELECT * FROM mps_sensor WHERE satellite_id = ? AND (isdel IS NULL OR isdel <> '1') ORDER BY sen_id", id);
        sat.put("sensors", sens);
        return sat;
    }

    /** 新增或更新卫星（含传感器整体替换）。返回卫星 id。 */
    public String saveSatellite(Map<String, Object> body) {
        String id = s(body, "id");
        if (id == null || id.isBlank()) id = uid();
        Map<String, Object> exist = one("SELECT id FROM mps_satellite WHERE id = ?", id);
        String satId = s(body, "satId");
        if (satId == null || satId.isBlank()) throw new IllegalArgumentException("卫星编号不能为空");
        String name = s(body, "satName");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("卫星名称不能为空");
        // TLE 兼容两种 key：前端统一传 satTle，历史调用可能传 sat_tle。
        // 读取不到时保留原值，避免误清空已有 TLE。
        String tle = s(body, "satTle");
        if (tle == null || tle.isBlank()) {
            tle = s(body, "sat_tle");
            if ((tle == null || tle.isBlank()) && exist != null) {
                Object old = one("SELECT sat_tle FROM mps_satellite WHERE id = ?", id).get("sat_tle");
                tle = old == null ? null : old.toString();
            }
        }
        // 编号唯一性：新增/编辑都校验，排除自身与已软删记录，避免同编号重复落库
        Integer dup = jdbc.queryForObject(
                "SELECT count(*) FROM mps_satellite WHERE sat_id = ? AND (isdel IS NULL OR isdel <> '1') AND id <> ?",
                Integer.class, satId, id);
        if (dup != null && dup > 0) throw new IllegalArgumentException("卫星编号「" + satId + "」已存在，请换一个编号");

        if (exist == null) {
            jdbc.update("INSERT INTO mps_satellite(id,sat_id,sat_name,sat_name_en,sat_color,sat_date,sat_group," +
                            "sat_owner,noradcatid,type,sat_rectype,sat_worktime,sat_datatransferspeed,sat_height," +
                            "description,sort,isdel,addtime,sat_tle) " +
                            "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    id, satId, name, val(s(body, "satNameEn")), val(s(body, "satColor")),
                    ts(s(body, "satDate")), val(s(body, "satGroup")), val(s(body, "satOwner")),
                    val(s(body, "noradcatid")), val(s(body, "type")), val(s(body, "satRectype")),
                    integer(s(body, "satWorktime")), num(s(body, "satDataTransferSpeed")),
                    val(s(body, "satHeight")), val(s(body, "description")),
                    integer(s(body, "sort")), "0", Timestamp.valueOf(LocalDateTime.now().format(TS)),
                    val(tle));
        } else {
            jdbc.update("UPDATE mps_satellite SET sat_id=?,sat_name=?,sat_name_en=?,sat_color=?,sat_date=?," +
                            "sat_group=?,sat_owner=?,noradcatid=?,type=?,sat_rectype=?,sat_worktime=?," +
                            "sat_datatransferspeed=?,sat_height=?,description=?,sort=?,sat_tle=? WHERE id=?",
                    satId, name, val(s(body, "satNameEn")), val(s(body, "satColor")),
                    ts(s(body, "satDate")), val(s(body, "satGroup")), val(s(body, "satOwner")),
                    val(s(body, "noradcatid")), val(s(body, "type")), val(s(body, "satRectype")),
                    integer(s(body, "satWorktime")), num(s(body, "satDataTransferSpeed")),
                    val(s(body, "satHeight")), val(s(body, "description")),                     integer(s(body, "sort")),
                    val(tle), id);
        }
        saveSensors(id, satId, body.get("sensors"));
        return id;
    }

    /** 整体替换某卫星的传感器（物理删除旧的，再插新的；软删会让历史载荷一直参与卫星跟踪 JOIN） */
    @SuppressWarnings("unchecked")
    private void saveSensors(String satId, String satCode, Object raw) {
        jdbc.update("DELETE FROM mps_sensor WHERE satellite_id = ?", satId);
        if (!(raw instanceof List)) return;
        for (Object o : (List<Object>) raw) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) o;
            String senId = s(m, "senId");
            if (senId == null || senId.isBlank()) continue;
            jdbc.update("INSERT INTO mps_sensor(id,satellite_id,sat_id,sen_id,sen_name,sen_code,sen_cxms," +
                            "sen_type,sen_resolution,sen_tilt,sen_width,sen_scenelength,sen_margin," +
                            "sen_dayworktime,sen_nightworktime,sen_opentime,sen_closetime,sen_tilttime," +
                            "sen_stabletime,sen_angle,sen_view,sen_polarization,sen_flight,sen_color," +
                            "isdel,addtime) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    uid(), satId, satCode, senId, val(s(m, "senName")), val(s(m, "senCode")),
                    val(s(m, "senCxms")), val(s(m, "senType")), val(s(m, "senResolution")),
                    num(s(m, "senTilt")), num(s(m, "senWidth")), num(s(m, "senSceneLength")),
                    num(s(m, "senMargin")), num(s(m, "senDayWorktime")), num(s(m, "senNightWorktime")),
                    num(s(m, "senOpenTime")), num(s(m, "senCloseTime")), num(s(m, "senTiltTime")),
                    num(s(m, "senStableTime")), val(s(m, "senAngle")), val(s(m, "senView")),
                    val(s(m, "senPolarization")), val(s(m, "senFlight")), val(s(m, "senColor")),
                    "0", Timestamp.valueOf(LocalDateTime.now().format(TS)));
        }
    }

    /** 硬删除卫星：连同传感器与地面站关联一起物理删除（列表不再显示，编号可复用） */
    public void deleteSatellite(String id) {
        jdbc.update("DELETE FROM mps_sensor WHERE satellite_id = ?", id);
        jdbc.update("DELETE FROM mps_station_sat WHERE satellite_id = ?", id);
        jdbc.update("DELETE FROM mps_satellite WHERE id = ?", id);
    }

    /** 卫星启停（isdel 取反，沿用旧系统 showTag） */
    public void toggleSatellite(String id) {
        jdbc.update("UPDATE mps_satellite SET isdel = CASE WHEN isdel='0' OR isdel IS NULL THEN '1' ELSE '0' END WHERE id = ?", id);
    }

    /** 编号唯一性校验：excludeId 用于编辑时排除自身 */
    public boolean codeExists(String field, String value, String excludeId) {
        Set<String> allowed = Set.of("sat_id", "noradcatid");
        if (!allowed.contains(field)) throw new IllegalArgumentException("不支持的校验字段");
        Integer n = (excludeId == null || excludeId.isBlank())
                ? jdbc.queryForObject("SELECT count(*) FROM mps_satellite WHERE " + field + " = ?", Integer.class, value)
                : jdbc.queryForObject("SELECT count(*) FROM mps_satellite WHERE " + field + " = ? AND id <> ?", Integer.class, value, excludeId);
        return n != null && n > 0;
    }

    /* ==================== 地面站 ==================== */

    public List<Map<String, Object>> listStations() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM mps_station WHERE isdel IS NULL OR isdel <> '1' ORDER BY code, name");
        for (Map<String, Object> r : rows) {
            List<Map<String, Object>> links = jdbc.queryForList(
                    "SELECT l.satellite_id, s.sat_id, s.sat_name, l.scope_r " +
                    "FROM mps_station_sat l LEFT JOIN mps_satellite s ON s.id = l.satellite_id " +
                    "WHERE l.station_id = ? ORDER BY s.sat_id", r.get("id"));
            r.put("sats", links);
        }
        return rows;
    }

    public Map<String, Object> stationDetail(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM mps_station WHERE id = ?", id);
        if (rows.isEmpty()) return null;
        Map<String, Object> st = new LinkedHashMap<>(rows.get(0));
        st.put("sats", jdbc.queryForList("SELECT satellite_id, scope, scope_r FROM mps_station_sat WHERE station_id = ?", id));
        return st;
    }

    /** 保存地面站（含关联卫星），返回 id */
    public String saveStation(Map<String, Object> body) {
        String id = s(body, "id");
        if (id == null || id.isBlank()) id = uid();
        String name = s(body, "name");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("地面站名称不能为空");
        String code = s(body, "code");
        if (code != null && !code.isBlank()) {
            Integer dup = jdbc.queryForObject(
                    "SELECT count(*) FROM mps_station WHERE code = ? AND (isdel IS NULL OR isdel <> '1') AND id <> ?",
                    Integer.class, code, id);
            if (dup != null && dup > 0) throw new IllegalArgumentException("地面站编码「" + code + "」已存在，请换一个编码");
        }
        Map<String, Object> exist = one("SELECT id FROM mps_station WHERE id = ?", id);
        if (exist == null) {
            jdbc.update("INSERT INTO mps_station(id,name,code,longitude,latitude,theheight,scope,util,antenna,minrad,isdel) " +
                            "VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    id, name, val(s(body, "code")), val(s(body, "longitude")), val(s(body, "latitude")),
                    val(s(body, "theheight")), val(s(body, "scope")), val(s(body, "util")),
                    val(s(body, "antenna")), val(s(body, "minrad")), "0");
        } else {
            jdbc.update("UPDATE mps_station SET name=?,code=?,longitude=?,latitude=?,theheight=?," +
                            "scope=?,util=?,antenna=?,minrad=?,isdel='0' WHERE id=?",
                    name, val(s(body, "code")), val(s(body, "longitude")), val(s(body, "latitude")),
                    val(s(body, "theheight")), val(s(body, "scope")), val(s(body, "util")),
                    val(s(body, "antenna")), val(s(body, "minrad")), id);
        }
        jdbc.update("DELETE FROM mps_station_sat WHERE station_id = ?", id);
        Object raw = body.get("sats");
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                String satId = String.valueOf(o);
                if (satId.isBlank()) continue;
                jdbc.update("INSERT INTO mps_station_sat(id,station_id,satellite_id) VALUES(?,?,?)", uid(), id, satId);
            }
        }
        return id;
    }

    /** 硬删除地面站：连同可接收卫星关联一起物理删除 */
    public void deleteStation(String id) {
        jdbc.update("DELETE FROM mps_station_sat WHERE station_id = ?", id);
        jdbc.update("DELETE FROM mps_station WHERE id = ?", id);
    }

    /* ==================== TLE ==================== */

    /** 按 NORAD 编号从 tle.ivanstanojevic.me 拉取两行根数 */
    public String fetchTle(String norad) {
        if (norad == null || !norad.matches("\\d{1,8}")) throw new IllegalArgumentException("NORAD 编号应为 1~8 位数字");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(TLE_URL + norad);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Accept", "application/json");
            if (conn.getResponseCode() != 200) throw new IllegalStateException("TLE 服务返回 HTTP " + conn.getResponseCode());
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            String json = sb.toString();
            String name = jsonStr(json, "name");
            String l1 = jsonStr(json, "line1");
            String l2 = jsonStr(json, "line2");
            if (l1 == null || l2 == null) throw new IllegalStateException("TLE 服务返回数据不完整");
            return (name == null ? "SAT-" + norad : name) + "\r\n" + l1 + "\r\n" + l2 + "\r\n";
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.warn("拉取 TLE 失败 norad={}: {}", norad, e.getMessage());
            throw new IllegalStateException("拉取 TLE 失败：" + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 从简单 JSON 串取字符串字段（不依赖 jackson-databind） */
    private String jsonStr(String json, String key) {
        String tag = "\"" + key + "\"";
        int i = json.indexOf(tag);
        if (i < 0) return null;
        i = json.indexOf(':', i + tag.length());
        if (i < 0) return null;
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder sb = new StringBuilder();
        i++;
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') break;
            if (c == '\\' && i < json.length()) {
                char n = json.charAt(i++);
                sb.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n == 't' ? '\t' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }

    /** TLE 两行格式校验，返回轨道概要 */
    public Map<String, Object> checkTle(String tle) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (tle == null || tle.isBlank()) throw new IllegalArgumentException("TLE 不能为空");
        String[] lines = tle.split("\\r\\n|\\n|\\r");
        if (lines.length < 2) throw new IllegalArgumentException("TLE 至少需要两行");
        String l1 = null, l2 = null;
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("1 ")) l1 = t;
            else if (t.startsWith("2 ")) l2 = t;
        }
        if (l1 == null || l2 == null) throw new IllegalArgumentException("报文不规范：缺少以 1 / 2 开头的两行根数");
        if (l1.length() < 64 || l2.length() < 64) throw new IllegalArgumentException("报文不规范：两行根数长度不足 64 字符");
        if (!l1.substring(2, 7).equals(l2.substring(2, 7)))
            throw new IllegalArgumentException("两行根数的卫星编号不一致");
        double rev = 0;
        try { rev = Double.parseDouble(l2.substring(52, 63).trim()); } catch (Exception ignored) { }
        r.put("ok", true);
        r.put("norad", l1.substring(2, 7).trim());
        r.put("epoch", l1.substring(18, 32).trim());
        r.put("revPerDay", rev);
        r.put("periodMin", rev > 0 ? Math.round(1440.0 / rev) : null);
        r.put("inclination", safeDouble(l2, 8, 16));
        return r;
    }

    private Object safeDouble(String s, int a, int b) {
        try { return Double.valueOf(s.substring(a, b).trim()); } catch (Exception e) { return null; }
    }
}
