package com.jLu.mapper;

// T514 [REQ-32] — sys_model_access 模型接入登记（ENTITY-32，db-design.md#逻辑数据模型）。
// API Key 不入库（plan.md#4.2），本 mapper 无任何密钥读写列。
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * SysModelAccessMapper — 模型接入登记表 CRUD（ENTITY-32）。
 *
 * @author jLU
 * @date 2026-12-12
 */
@Mapper
public interface SysModelAccessMapper {

    /** 全量台账（按创建时间倒序） */
    @Select("SELECT id, model_name, provider, access_mode, base_url, status, remark, version, created_at, updated_at "
            + "FROM sys_model_access ORDER BY created_at DESC, id DESC")
    List<Map<String, Object>> findAll();

    /** 按 ID 查询 */
    @Select("SELECT id, model_name, provider, access_mode, base_url, status, remark, version, created_at, updated_at "
            + "FROM sys_model_access WHERE id = #{id}")
    Map<String, Object> findById(@Param("id") long id);

    /** 模型名称查重 */
    @Select("SELECT COUNT(*) FROM sys_model_access WHERE model_name = #{modelName}")
    int countByModelName(@Param("modelName") String modelName);

    /** 模型名称查重（排除自身，编辑用） */
    @Select("SELECT COUNT(*) FROM sys_model_access WHERE model_name = #{modelName} AND id <> #{id}")
    int countByModelNameExcludeId(@Param("modelName") String modelName, @Param("id") long id);

    /**
     * 登记插入 + 回填自增 id（单 Map 参数规避 MyBatis 多参 keyProperty 歧义，范式对齐 SysUserMapper.insert）。
     *
     * @param params 含 modelName、provider、accessMode、baseUrl、remark 的参数 Map，执行后 id 键回填自增主键
     * @return 影响行数
     */
    @Insert("INSERT INTO sys_model_access (model_name, provider, access_mode, base_url, status, remark) "
            + "VALUES (#{modelName}, #{provider}, #{accessMode}, #{baseUrl}, 1, #{remark})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Map<String, Object> params);

    /** 编辑登记（版本 CAS 防覆盖）：0 行=并发冲突或不存在 */
    @Update("UPDATE sys_model_access SET model_name = #{modelName}, provider = #{provider}, "
            + "access_mode = #{accessMode}, base_url = #{baseUrl}, remark = #{remark}, version = version + 1 "
            + "WHERE id = #{id} AND version = #{expectedVersion}")
    int updateVersioned(@Param("id") long id, @Param("modelName") String modelName,
                        @Param("provider") String provider, @Param("accessMode") String accessMode,
                        @Param("baseUrl") String baseUrl, @Param("remark") String remark,
                        @Param("expectedVersion") long expectedVersion);

    /** 启停用（软状态，版本 CAS 防覆盖）：0 行=并发冲突或不存在 */
    @Update("UPDATE sys_model_access SET status = #{status}, version = version + 1 "
            + "WHERE id = #{id} AND version = #{expectedVersion}")
    int updateStatusVersioned(@Param("id") long id, @Param("status") int status,
                              @Param("expectedVersion") long expectedVersion);
}
