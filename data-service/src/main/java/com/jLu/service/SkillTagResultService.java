package com.jLu.service;

// Implements: [REQ-18][REQ-19][AC-23][INV-03] tasks.md T091/T092 — 打标结果落库服务
// plan.md#3.4 落库翻译表：原始标签原文保留自动生效（存在即生效）、已映射→skill_tag_mapping(mapped_by=AI)、
// 待映射→不建映射行；标准映射只新增关联不覆盖原文（INV-03）；标签生效与本轮发布状态正交（plan.md#1.3 风险②）。
import com.jLu.dto.TagMappingItem;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SkillTagResultService {

    /** tag-mappings.status 词表（AI 响应词表，plan.md#3.4 翻译表；两套词表不得混用）。 */
    static final String STATUS_MAPPED = "已映射";
    static final String STATUS_UNMAPPED = "待映射";

    /** mapped_by 词表（db-design.md#ENTITY-16）：AI 自动映射。 */
    static final String MAPPED_BY_AI = "AI";

    private final RawSkillTagMapper rawSkillTagMapper;
    private final SkillTagMappingMapper skillTagMappingMapper;

    public SkillTagResultService(RawSkillTagMapper rawSkillTagMapper,
                                 SkillTagMappingMapper skillTagMappingMapper) {
        this.rawSkillTagMapper = rawSkillTagMapper;
        this.skillTagMappingMapper = skillTagMappingMapper;
    }

    /**
     * 保存技能抽取结果：原始标签按记录落库，tag_text=原文（INV-03 不改写/不翻译/不统一大小写）。
     * 幂等：已有原始标签成果的记录跳过（复用成功结果，AC-45 不重复创建记录）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveSkillExtractionResults(long taskId, Map<Long, List<String>> tagsByRecordId) {
        if (tagsByRecordId == null) {
            throw new IllegalArgumentException("tagsByRecordId 不可为 null");
        }
        Set<Long> alreadyTagged = new HashSet<Long>(rawSkillTagMapper.findRecordIdsWithRawTags(taskId));
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (Map.Entry<Long, List<String>> entry : tagsByRecordId.entrySet()) {
            Long recordId = entry.getKey();
            if (recordId == null || entry.getValue() == null) {
                throw new IllegalArgumentException("抽取结果含空记录 ID 或空标签列表");
            }
            if (alreadyTagged.contains(recordId)) {
                continue;   // 复用成功结果：不覆盖既有原文标签（AC-45/INV-03）
            }
            for (String tagText : entry.getValue()) {
                if (tagText == null) {
                    throw new IllegalArgumentException("原始标签原文不可为 null");
                }
                Map<String, Object> row = new HashMap<String, Object>();
                row.put("record_id", recordId);
                row.put("tag_text", tagText);
                rows.add(row);
            }
        }
        if (!rows.isEmpty()) {
            rawSkillTagMapper.insertBatch(rows);
        }
    }

    /**
     * 保存标签映射结果（plan.md#3.4 翻译表）：
     * 已映射 → 新建 skill_tag_mapping（mapped_by=AI）自动生效；待映射 → 不建映射行，留待数据分析员映射。
     * 词表外取值显式失败（Fail-Fast，不静默丢弃）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveTagMappingResults(List<TagMappingItem> items) {
        if (items == null) {
            throw new IllegalArgumentException("items 不可为 null");
        }
        for (TagMappingItem item : items) {
            if (item == null || item.getRawTagId() == null || item.getStatus() == null) {
                throw new IllegalArgumentException("标签映射结果缺 rawTagId/status");
            }
            if (STATUS_MAPPED.equals(item.getStatus())) {
                // standardTagKey/standardTagValue 成对（ai-service 结构校验）；standardTagKey=标准标签 ID
                if (item.getStandardTagKey() == null || item.getStandardTagValue() == null) {
                    throw new IllegalStateException(
                            "已映射必须携带 standardTagKey/standardTagValue 成对值：" + item.getRawTagId());
                }
                skillTagMappingMapper.insertMapping(
                        Long.parseLong(item.getRawTagId()),
                        Long.parseLong(item.getStandardTagKey()),
                        MAPPED_BY_AI);
            } else if (STATUS_UNMAPPED.equals(item.getStatus())) {
                // 待映射不建映射行（plan.md#3.4 翻译表）
            } else {
                throw new IllegalStateException("标签映射状态词表越界：" + item.getStatus());
            }
        }
    }

    /** 已有原始标签成果的记录（重试复用成功结果依据，AC-45）。 */
    public Set<Long> findRecordIdsWithRawTags(long taskId) {
        return new HashSet<Long>(rawSkillTagMapper.findRecordIdsWithRawTags(taskId));
    }

    /** 尚无标准映射的原始标签（标签映射环节输入）。 */
    public List<Map<String, Object>> findRawTagsWithoutMapping(long taskId) {
        return rawSkillTagMapper.findRawTagsWithoutMapping(taskId);
    }

    /** 已映射标准技能标签名（岗位分类/AI 协同输入 skills 参考，plan.md#3.4）。 */
    public List<Map<String, Object>> findStandardTagNamesByRecordIds(List<Long> recordIds) {
        if (recordIds == null || recordIds.isEmpty()) {
            return new ArrayList<Map<String, Object>>();
        }
        return rawSkillTagMapper.findStandardTagNamesByRecordIds(recordIds);
    }
}
