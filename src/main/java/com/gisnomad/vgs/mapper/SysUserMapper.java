package com.gisnomad.vgs.mapper;

import com.gisnomad.vgs.entity.SysUser;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("SELECT * FROM sys_user WHERE username = #{username} AND deletetime IS NULL LIMIT 1")
    SysUser findByUsername(@Param("username") String username);

    /** 取用户角色 value（如 admin），关联 sys_user_role / sys_role */
    @Select("SELECT r.value FROM sys_role r " +
            "JOIN sys_user_role ur ON ur.roleid = r.id " +
            "WHERE ur.userid = #{userId} AND r.deletetime IS NULL")
    List<String> findRolesByUserId(@Param("userId") String userId);

    /** 取用户权限码（sys_permission.perms，如 simulation/management/ok-admin） */
    @Select("SELECT DISTINCT p.perms FROM sys_permission p " +
            "JOIN sys_role_permission rp ON rp.permissionid = p.id " +
            "JOIN sys_user_role ur ON ur.roleid = rp.roleid " +
            "WHERE ur.userid = #{userId} AND p.deletetime IS NULL AND p.perms IS NOT NULL")
    List<String> findPermsByUserId(@Param("userId") String userId);
}
