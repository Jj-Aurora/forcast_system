package com.jLu.mapper;

// Implements: [REQ-05][AC-07] tasks.md T068 — db-design.md#ENTITY-11 import_field_mapping
// 库内词表（db-design ENUM）：match_type= CACHE|EXACT|DICT|AI_SEMANTIC|MANUAL|NULL（NULL=未映射）
//                             status= PENDING|CONFIRMED|UNMAPPED；与 DTO 词表经 plan.md#3.4 翻译表换算，不混用
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Mapper
public interface ImportFieldMappingMapper {

    @Insert("INSERT INTO import_field_mapping (task_id, source_field, target_field, match_type, confidence, status) "
            + "VALUES (#{taskId}, #{sourceField}, #{targetField}, #{matchType}, #{confidence}, #{status})")
    int insertRow(@Param("taskId") Long taskId,
                  @Param("sourceField") String sourceField,
                  @Param("targetField") String targetField,
                  @Param("matchType") String matchType,
                  @Param("confidence") BigDecimal confidence,
                  @Param("status") String status);

    /** 按插入顺序（id）回读，保持来源表头顺序（AC-07 未映射行同样保留） */
    @Select("SELECT id, task_id, source_field, target_field, match_type, confidence, status "
            + "FROM import_field_mapping WHERE task_id = #{taskId} ORDER BY id")
    List<Map<String, Object>> findByTaskId(@Param("taskId") Long taskId);

    // Implements: [REQ-05][AC-07] tasks.md T071 — 确认保存最终映射前替换该任务预映射行
    // （UNIQUE(task_id, source_field) 与 plan.md#2.7"保存映射"：最终映射整体替换预映射）
    @Delete("DELETE FROM import_field_mapping WHERE task_id = #{taskId}")
    int deleteByTask(@Param("taskId") Long taskId);
}
