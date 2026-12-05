package com.jLu.mapper;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

/**
 * SysUserMapper — 用户表 CRUD（管理员后台扩展）
 * Implements: [ENTITY-01] [REQ-03] — tasks.md T052
 */
@Mapper
public interface SysUserMapper {

    /** 按用户名查询（登录入口） */
    @Select("SELECT id, username, password_hash, real_name, department, city, status, created_at " +
            "FROM sys_user WHERE username = #{username}")
    Map<String, Object> findByUsername(@Param("username") String username);

    /** 按 ID 查询单用户（/auth/me 会话恢复取用户名，tasks.md T406-④；含版本=用户详情，T406-⑦） */
    @Select("SELECT id, username, real_name, department, city, status, version, created_at " +
            "FROM sys_user WHERE id = #{id}")
    Map<String, Object> findById(@Param("id") long id);

    /** 用户名查重 */
    @Select("SELECT COUNT(*) FROM sys_user WHERE username = #{username}")
    int countByUsername(@Param("username") String username);

    /** 注册插入 + 返回自增 id */
    @Insert("INSERT INTO sys_user (username, password_hash, status) VALUES (#{username}, #{passwordHash}, 1)")
    @Options(useGeneratedKeys = true, keyProperty = "userId")
    void insert(@Param("username") String username,
                @Param("passwordHash") String passwordHash,
                @Param("userId") java.util.concurrent.atomic.AtomicLong holder);

    // ===== 管理员扩展 =====

    /** 分页查询（status 可选过滤） */
    @Select("SELECT id, username, real_name, department, city, status, version, created_at " +
            "FROM sys_user WHERE 1=1 " +
            "<if test='status != null'>AND status = #{status}</if> " +
            "ORDER BY created_at DESC LIMIT #{offset}, #{limit}")
    List<Map<String, Object>> findPage(@Param("status") Integer status,
                                       @Param("offset") int offset,
                                       @Param("limit") int limit);

    /** 修改用户资料（版本 CAS 防覆盖，plan.md#3.3 修改用户 409，T406-⑦）：0 行=并发冲突或不存在 */
    @Update("UPDATE sys_user SET username = #{username}, version = version + 1 " +
            "WHERE id = #{id} AND version = #{expectedVersion}")
    int updateUserVersioned(@Param("id") Long id, @Param("username") String username,
                            @Param("expectedVersion") long expectedVersion);

    /** 更新用户状态（启用/停用） */
    @Update("UPDATE sys_user SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") int status);

    /** 总记录数 */
    @Select("SELECT COUNT(*) FROM sys_user")
    int countTotal();
}
