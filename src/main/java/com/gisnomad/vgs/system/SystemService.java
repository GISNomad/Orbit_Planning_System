package com.gisnomad.vgs.system;

import com.gisnomad.vgs.auth.LegacyPasswordEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 系统管理：操作/登录日志、用户、角色、权限，读写老库 vgs_dz.sys_* 表。 */
@Service
public class SystemService {

    private static final Logger log = LoggerFactory.getLogger(SystemService.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired private JdbcTemplate jdbc;

    private String s(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v == null ? null : String.valueOf(v).trim();
    }
    private Object val(String v) { return v == null || v.isBlank() ? null : v; }
    private String uid() { return UUID.randomUUID().toString().replace("-", ""); }
    private Map<String, Object> one(String sql, Object... a) {
        List<Map<String, Object>> l = jdbc.queryForList(sql, a);
        return l.isEmpty() ? null : l.get(0);
    }

    /* ==================== 日志 ==================== */

    /**
     * 日志查询：type=op|login。kw 关键字、from/to 时间、分页。
     * 操作日志 4.9w 条，必须分页 + 关键字索引式 LIKE（老库无索引，靠 limit 控制）。
     */
    public Map<String, Object> logs(String type, String kw, String from, String to, int page, int size) {
        boolean op = !"login".equals(type);
        String table = op ? "sys_log" : "sys_log_login";
        String timeCol = op ? "acttime" : "addtime";
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (kw != null && !kw.isBlank()) {
            String k = "%" + kw.toLowerCase() + "%";
            if (op) {
                where.append(" AND (lower(coalesce(actionkey,'')) LIKE ? OR lower(coalesce(requestpath,'')) LIKE ?")
                     .append(" OR lower(coalesce(description,'')) LIKE ? OR lower(coalesce(userid,'')) LIKE ?");
                args.add(k); args.add(k); args.add(k); args.add(k);
                // 支持按用户名过滤：先查出匹配的 userid
                List<String> uids = jdbc.queryForList(
                        "SELECT id FROM sys_user WHERE lower(username) LIKE ? OR lower(realname) LIKE ?",
                        String.class, k, k);
                if (!uids.isEmpty()) {
                    where.append(" OR userid IN (" + String.join(",", Collections.nCopies(uids.size(), "?")) + ")");
                    args.addAll(uids);
                }
                where.append(")");
            } else {
                where.append(" AND (lower(coalesce(username,'')) LIKE ? OR lower(coalesce(remark,'')) LIKE ?")
                     .append(" OR lower(coalesce(ipaddress,'')) LIKE ?)");
                args.add(k); args.add(k); args.add(k);
            }
        }
        if (from != null && !from.isBlank()) { where.append(" AND ").append(timeCol).append(" >= ? "); args.add(from + " 00:00:00"); }
        if (to != null && !to.isBlank()) { where.append(" AND ").append(timeCol).append(" <= ? "); args.add(to + " 23:59:59"); }

        Long total = jdbc.queryForObject("SELECT count(*) FROM " + table + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size); pageArgs.add((long) (page - 1) * size);
        String cols = op
                ? "id,acttime,method,actionkey,requestpath,userid,description,status,ipaddress,useragent"
                : "id,type,ipaddress,status,remark,addtime,username";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT " + cols + " FROM " + table + where + " ORDER BY " + timeCol + " DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        // 操作日志补用户名
        if (op) {
            Set<String> ids = new HashSet<>();
            for (Map<String, Object> r : rows) if (r.get("userid") != null) ids.add(String.valueOf(r.get("userid")));
            if (!ids.isEmpty()) {
                Map<String, String> names = new HashMap<>();
                List<Map<String, Object>> us = jdbc.queryForList(
                        "SELECT id,username,realname FROM sys_user WHERE id IN (" +
                        String.join(",", Collections.nCopies(ids.size(), "?")) + ")", ids.toArray());
                for (Map<String, Object> u : us) names.put(String.valueOf(u.get("id")),
                        (u.get("realname") == null ? "" : u.get("realname") + " ") + (u.get("username") == null ? "" : u.get("username")));
                for (Map<String, Object> r : rows) r.put("username", names.get(String.valueOf(r.get("userid"))));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.put("total", total == null ? 0 : total);
        out.put("page", page);
        out.put("size", size);
        return out;
    }

    public Map<String, Object> logStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opTotal", jdbc.queryForObject("SELECT count(*) FROM sys_log", Long.class));
        m.put("loginTotal", jdbc.queryForObject("SELECT count(*) FROM sys_log_login", Long.class));
        Object lastOp = jdbc.queryForObject("SELECT max(acttime) FROM sys_log", Object.class);
        Object lastLogin = jdbc.queryForObject("SELECT max(addtime) FROM sys_log_login", Object.class);
        m.put("lastOp", lastOp == null ? "" : String.valueOf(lastOp).replace(".0", ""));
        m.put("lastLogin", lastLogin == null ? "" : String.valueOf(lastLogin).replace(".0", ""));
        return m;
    }

    /* ==================== 用户 ==================== */

    public List<Map<String, Object>> users() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id,username,realname,email,phone,status,sort,addtime FROM sys_user " +
                "WHERE deletetime IS NULL ORDER BY sort NULLS LAST, username");
        for (Map<String, Object> r : rows) {
            List<String> roles = jdbc.queryForList(
                    "SELECT r.name FROM sys_role r JOIN sys_user_role ur ON ur.roleid=r.id " +
                    "WHERE ur.userid=? AND r.deletetime IS NULL", String.class, r.get("id"));
            r.put("roles", roles);
        }
        return rows;
    }

    public String saveUser(Map<String, Object> body) {
        String id = s(body, "id");
        String username = s(body, "username");
        String realname = s(body, "realname");
        if (username == null || username.isBlank()) throw new IllegalArgumentException("账号不能为空");
        if (realname == null || realname.isBlank()) throw new IllegalArgumentException("姓名不能为空");
        boolean isNew = id == null || id.isBlank();
        if (isNew) id = uid();
        Integer dup = jdbc.queryForObject(
                "SELECT count(*) FROM sys_user WHERE username=? AND deletetime IS NULL AND id<>?",
                Integer.class, username, id);
        if (dup != null && dup > 0) throw new IllegalArgumentException("账号「" + username + "」已存在");
        String pwd = s(body, "password");
        if (isNew && (pwd == null || pwd.isBlank())) throw new IllegalArgumentException("新增用户必须设置初始密码");
        String encoded = pwd == null || pwd.isBlank() ? null : LegacyPasswordEncoder.encode(pwd);
        String status = s(body, "status");
        String sort = s(body, "sort");
        if (isNew) {
            jdbc.update("INSERT INTO sys_user(id,username,realname,email,phone,password,status,sort,addtime) " +
                            "VALUES(?,?,?,?,?,?,?,?,?)",
                    id, username, realname, val(s(body, "email")), val(s(body, "phone")),
                    encoded, status == null ? "0" : status, sort == null || sort.isBlank() ? 0 : Integer.valueOf(sort),
                    Timestamp.valueOf(LocalDateTime.now().format(TS)));
        } else {
            String sql = "UPDATE sys_user SET username=?,realname=?,email=?,phone=?,status=?,sort=?,updatetime=?";
            List<Object> a = new ArrayList<>(Arrays.asList(username, realname,
                    val(s(body, "email")), val(s(body, "phone")),
                    status == null ? "0" : status,
                    sort == null || sort.isBlank() ? 0 : Integer.valueOf(sort),
                    Timestamp.valueOf(LocalDateTime.now().format(TS))));
            if (encoded != null) { sql += ",password=?"; a.add(encoded); }
            sql += " WHERE id=?"; a.add(id);
            jdbc.update(sql, a.toArray());
        }
        // 角色分配
        Object rawRoles = body.get("roles");
        jdbc.update("DELETE FROM sys_user_role WHERE userid=?", id);
        if (rawRoles instanceof List) {
            for (Object o : (List<?>) rawRoles) {
                String rid = String.valueOf(o);
                if (rid.isBlank() || one("SELECT id FROM sys_role WHERE id=?", rid) == null) continue;
                jdbc.update("INSERT INTO sys_user_role(id,userid,roleid) VALUES(?,?,?)", uid(), id, rid);
            }
        }
        return id;
    }

    public void resetPassword(String id, String password) {
        if (password == null || password.isBlank()) throw new IllegalArgumentException("密码不能为空");
        if (password.length() < 6) throw new IllegalArgumentException("密码至少 6 位");
        jdbc.update("UPDATE sys_user SET password=?,updatetime=? WHERE id=?",
                LegacyPasswordEncoder.encode(password), Timestamp.valueOf(LocalDateTime.now().format(TS)), id);
    }

    public void deleteUser(String id) {
        jdbc.update("UPDATE sys_user SET deletetime=? WHERE id=?", Timestamp.valueOf(LocalDateTime.now().format(TS)), id);
        jdbc.update("DELETE FROM sys_user_role WHERE userid=?", id);
    }

    /* ==================== 角色 / 权限 ==================== */

    public List<Map<String, Object>> roles() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id,name,value,remark,sort,status FROM sys_role WHERE deletetime IS NULL ORDER BY sort NULLS LAST,name");
        for (Map<String, Object> r : rows) {
            List<String> perms = jdbc.queryForList(
                    "SELECT p.value FROM sys_permission p JOIN sys_role_permission rp ON rp.permissionid=p.id " +
                    "WHERE rp.roleid=? AND p.deletetime IS NULL ORDER BY p.sort", String.class, r.get("id"));
            List<String> users = jdbc.queryForList(
                    "SELECT u.username FROM sys_user u JOIN sys_user_role ur ON ur.userid=u.id " +
                    "WHERE ur.roleid=? AND u.deletetime IS NULL", String.class, r.get("id"));
            r.put("perms", perms);
            r.put("users", users);
        }
        return rows;
    }

    public List<Map<String, Object>> permissions() {
        return jdbc.queryForList("SELECT id,name,value,url,perms,type,sort,status FROM sys_permission " +
                "WHERE deletetime IS NULL ORDER BY sort NULLS LAST");
    }

    public String saveRole(Map<String, Object> body) {
        String id = s(body, "id");
        String name = s(body, "name");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("角色名称不能为空");
        boolean isNew = id == null || id.isBlank();
        if (isNew) id = uid();
        String value = s(body, "value");
        if (value != null && !value.isBlank()) {
            Integer dup = jdbc.queryForObject("SELECT count(*) FROM sys_role WHERE value=? AND deletetime IS NULL AND id<>?",
                    Integer.class, value, id);
            if (dup != null && dup > 0) throw new IllegalArgumentException("角色标识「" + value + "」已存在");
        }
        String sort = s(body, "sort");
        if (isNew) {
            jdbc.update("INSERT INTO sys_role(id,name,value,remark,sort,status,addtime) VALUES(?,?,?,?,?,?,?)",
                    id, name, val(value), val(s(body, "remark")),
                    sort == null || sort.isBlank() ? 0 : Integer.valueOf(sort),
                    s(body, "status") == null ? "0" : s(body, "status"),
                    Timestamp.valueOf(LocalDateTime.now().format(TS)));
        } else {
            jdbc.update("UPDATE sys_role SET name=?,value=?,remark=?,sort=?,status=?,updatetime=? WHERE id=?",
                    name, val(value), val(s(body, "remark")),
                    sort == null || sort.isBlank() ? 0 : Integer.valueOf(sort),
                    s(body, "status") == null ? "0" : s(body, "status"),
                    Timestamp.valueOf(LocalDateTime.now().format(TS)), id);
        }
        Object raw = body.get("perms");
        jdbc.update("DELETE FROM sys_role_permission WHERE roleid=?", id);
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                String pid = String.valueOf(o);
                if (pid.isBlank() || one("SELECT id FROM sys_permission WHERE id=?", pid) == null) continue;
                jdbc.update("INSERT INTO sys_role_permission(id,roleid,permissionid,addtime) VALUES(?,?,?,?)",
                        uid(), id, pid, Timestamp.valueOf(LocalDateTime.now().format(TS)));
            }
        }
        return id;
    }

    public void deleteRole(String id) {
        Map<String, Object> r = one("SELECT value FROM sys_role WHERE id=?", id);
        if (r != null && "admin".equals(r.get("value"))) throw new IllegalArgumentException("系统管理员角色不可删除");
        jdbc.update("UPDATE sys_role SET deletetime=? WHERE id=?", Timestamp.valueOf(LocalDateTime.now().format(TS)), id);
        jdbc.update("DELETE FROM sys_role_permission WHERE roleid=?", id);
        jdbc.update("DELETE FROM sys_user_role WHERE roleid=?", id);
    }
}
