package com.jLu.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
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

    /** 角色码 → 角色 ID（五类固定角色分配，T406-⑦）；无行=角色种子缺失（显式失败，不静默跳过） */
    @Select("SELECT id FROM sys_role WHERE role_code = #{roleCode}")
    Long findRoleIdByCode(@Param("roleCode") String roleCode);

    /** 清除用户全部角色分配（整体替换语义，T406-⑦） */
    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int deleteUserRoles(@Param("userId") Long userId);

    /** 写入一条用户角色分配（T406-⑦） */
    @Insert("INSERT INTO sys_user_role (user_id, role_id) VALUES (#{userId}, #{roleId})")
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);
}
