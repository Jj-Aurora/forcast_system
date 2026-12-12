package com.jLu.mapper;

// Implements: [REQ-19][AC-25][AC-46][INV-18] tasks.md T120/T122 — 标准技能标签维护与合并本地迁移持久化
// db-design.md#ENTITY-14 standard_skill_tag、#ENTITY-15 skill_tag_category、#ENTITY-16 skill_tag_mapping；
// 动态 SQL 一律走 MyBatis XML（同包 SkillTagAdminMapper.xml）。
// 合并本地迁移（INV-18）：岗位映射归并到保留标签、源标签最终提交才停用。
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface SkillTagAdminMapper {

    /** 标准技能标签列表/查询（keyword=标签名模糊、categoryName=分类精确，均可空）。 */
    List<Map<String, Object>> findTags(@Param("keyword") String keyword,
                                       @Param("categoryName") String categoryName);

    /** 标准技能标签详情（含分类名），无则 null。 */
    Map<String, Object> findById(@Param("id") Long id);

    /** 标签分类 ID（五类固定字典，db-design.md#ENTITY-15），无则 null。 */
    Long findCategoryId(@Param("categoryName") String categoryName);

    /** 初始化五类固定分类字典行（skill_tag_category，uk_category_name）。 */
    int insertCategory(@Param("categoryName") String categoryName, @Param("sortNo") int sortNo);

    /** 新增标准技能标签（ACTIVE，INV-18 默认启用）。 */
    int insertTag(@Param("tagName") String tagName, @Param("categoryId") Long categoryId,
                  @Param("createdBy") Long createdBy);

    /** 按标签名查 ID（uk_tag_name 判重），无则 null。 */
    Long findIdByName(@Param("tagName") String tagName);

    /** 乐观版本防覆盖：仅当行内容未被他人修改（updated_at 未变）时更新，0 行=版本冲突。 */
    int updateTag(@Param("id") Long id, @Param("tagName") String tagName,
                  @Param("categoryId") Long categoryId,
                  @Param("expectedUpdatedAt") LocalDateTime expectedUpdatedAt);

    /** 合并最终提交：岗位映射归并到保留标签（skill_tag_mapping 迁移，INV-18）。 */
    int migrateMappings(@Param("sourceTagIds") List<Long> sourceTagIds,
                        @Param("targetTagId") Long targetTagId);

    /** 合并最终提交：停用源标签（ACTIVE→DISABLED，INV-18）。 */
    int disableTags(@Param("sourceTagIds") List<Long> sourceTagIds);

    /** 批量存在性校验：返回存在且启用（ACTIVE）的标签 ID（plan.md#3.4 /internal/skills/tags/existence）。 */
    List<Long> findExistingActiveIds(@Param("tagIds") List<Long> tagIds);

    /** 映射追溯（plan.md#3.3 GET /skills/tags/mappings）：原始标签全量含待映射行。 */
    List<Map<String, Object>> findTagMappingTrace();

    /** 待映射且说法一致（忽略大小写与首尾空格）的原始标签 ID（REQ-19「新增后再映射」，2026-12-08 裁决）。 */
    List<Long> findPendingRawTagIdsByName(@Param("tagName") String tagName);

    /** 新增后再映射落库：建 MANUAL 映射，只新增关联不覆盖原文（INV-03）。 */
    int insertTagMapping(@Param("rawTagId") Long rawTagId, @Param("standardTagId") Long standardTagId);
}
