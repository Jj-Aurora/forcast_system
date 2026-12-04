package com.jLu.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * SysRoleMapper — 角色与用户角色关联查询
 * Implements: [ENTITY-02] [REL-01] [REQ-01] — tasks.md T048
 */
@Mapper
public interface SysRoleMapper {

    /** 登录后查询用户角色编码集合（角色编码即 RoleCode 枚举值） */
    @Select("SELECT r.role_code FROM sys_role r " +
            "INNER JOIN sys_user_role ur ON r.id = ur.role_id " +
            "WHERE ur.user_id = #{userId}")
    List<String> findRoleCodesByUserId(@Param("userId") Long userId);
}
