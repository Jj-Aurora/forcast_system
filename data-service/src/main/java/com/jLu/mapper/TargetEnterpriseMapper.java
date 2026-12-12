package com.jLu.mapper;

// Implements: [REQ-10][AC-15][INV-04] tasks.md T102/T123/T124 — target_enterprise 目标企业（ENTITY-17）
// 目标企业覆盖率 = 已覆盖目标企业数 ÷ 目标企业清单总数 × 100%（spec.md 术语表）；
// 已覆盖=清单中企业（清洗后名称）出现在筛选范围岗位数据中；清单为空显示"暂无覆盖率"（AC-15）。
// 清单维护（T124）：增删与审计同事务；软数智云归属由 AI 异步判定后单独更新（判定前 NULL=未判定，
// 不以 0 冒充），任何人工写入口均不存在（INV-04）；version 乐观锁防并发覆盖（删除带版本 → 409）。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/** 目标企业清单查询与维护（软数智云归属由 AI 判定，不可人工修正，INV-04）。 */
@Mapper
public interface TargetEnterpriseMapper {

    /** 清单总数（覆盖率分母）。 */
    @Select("SELECT COUNT(*) FROM target_enterprise")
    long countAll();

    /** 已覆盖目标企业数（覆盖率分子；正式/有效/非重复条件统一施加，INV-01；SQL 见同包 XML）。 */
    long countCovered(@Param("f") AnalysisFilter f);

    // ===== 清单维护（T123/T124，plan.md#3.3 /enterprises/targets） =====

    /** 清单查询（keyword=企业名模糊，可空；动态 SQL 见同包 XML）。 */
    List<Map<String, Object>> findTargets(@Param("keyword") String keyword);

    /** 按 ID 读取单行（含 version 乐观锁）。列别名驼峰，规避 map-underscore-to-camel-case 差异。 */
    @Select("SELECT id, enterprise_name AS enterpriseName, source, status, created_by AS createdBy, "
            + "is_soft_data_intel_cloud AS isSoftDataIntelCloud, version, "
            + "created_at AS createdAt, updated_at AS updatedAt FROM target_enterprise WHERE id = #{id}")
    Map<String, Object> findById(@Param("id") Long id);

    /** 按基础清洗后企业名查 ID（uk_target_enterprise 重名校验）。 */
    @Select("SELECT id FROM target_enterprise WHERE enterprise_name = #{enterpriseName}")
    Long findIdByName(@Param("enterpriseName") String enterpriseName);

    /** 新增目标企业（source=MANUAL/IMPORT；is_soft_data_intel_cloud 固定 NULL=未判定，INV-04 无写入口）。 */
    @Insert("INSERT INTO target_enterprise (enterprise_name, source, status, created_by, is_soft_data_intel_cloud) "
            + "VALUES (#{enterpriseName}, #{source}, 'ACTIVE', #{createdBy}, NULL)")
    int insertTarget(@Param("enterpriseName") String enterpriseName,
                     @Param("source") String source,
                     @Param("createdBy") Long createdBy);

    /** 带版本删除（乐观锁条件删除，版本不匹配 0 行 → 409，plan.md#3.3）。 */
    @Delete("DELETE FROM target_enterprise WHERE id = #{id} AND version = #{version}")
    int deleteByIdAndVersion(@Param("id") Long id, @Param("version") int version);

    /** 待 AI 软数智云判定的企业（is_soft_data_intel_cloud IS NULL=未判定）。 */
    @Select("SELECT id, enterprise_name FROM target_enterprise WHERE is_soft_data_intel_cloud IS NULL ORDER BY id")
    List<Map<String, Object>> findPendingSoftJudgment();

    /** 归属单独更新（plan.md#2.7）：仅写 AI 判定值并递增 version，条件=仍未判定（幂等防重复判定）。 */
    @Update("UPDATE target_enterprise SET is_soft_data_intel_cloud = #{flag}, version = version + 1 "
            + "WHERE id = #{id} AND is_soft_data_intel_cloud IS NULL")
    int updateSoftDataIntelCloud(@Param("id") Long id, @Param("flag") int flag);
}
