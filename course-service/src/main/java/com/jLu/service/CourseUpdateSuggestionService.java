package com.jLu.service;

// Implements: [REQ-21][REQ-22][AC-27][INV-12] tasks.md T129~T132 — 课程更新建议受理（维护→建议→审批链路）
// db-design.md#ENTITY-26/27：新建/修改均生成课程更新建议（status=PENDING 待审批）+变更项，
// 专业负责人审批（T141/T142）后才写入正式实体表；本服务只创建 PENDING，不动审批状态（plan.md#2.3 状态机）。
// 重复提交判定（plan.md#3.6 409）：同对象类型下已有 PENDING INSERT 建议且标识字段一致。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.CourseUpdateItemRequest;
import com.jLu.dto.CourseUpdateSuggestionView;
import com.jLu.mapper.CourseUpdateSuggestionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 课程更新建议受理服务（基础维护端点共用）。 */
@Service
public class CourseUpdateSuggestionService {

    /** 创建即提交→PENDING（plan.md#2.3：教师提交课程更新建议→待审批）。 */
    static final String STATUS_PENDING = "PENDING";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final CourseUpdateSuggestionMapper courseUpdateSuggestionMapper;

    public CourseUpdateSuggestionService(CourseUpdateSuggestionMapper courseUpdateSuggestionMapper) {
        this.courseUpdateSuggestionMapper = courseUpdateSuggestionMapper;
    }

    /** 记录一条变更：课程更新建议（PENDING）+变更项（同一本地事务）。 */
    @Transactional(rollbackFor = Exception.class)
    public CourseUpdateSuggestionView recordChange(Long userId, String changeType, String targetType,
                                                   Long targetId, Map<String, Object> changePayload) {
        CourseUpdateItemRequest item = new CourseUpdateItemRequest();
        item.setChangeType(changeType);
        item.setTargetType(targetType);
        item.setTargetId(targetId == null ? null : String.valueOf(targetId));
        item.setChangePayload(changePayload);
        long suggestionId = createSuggestion(userId, Collections.singletonList(item));
        CourseUpdateSuggestionView view = new CourseUpdateSuggestionView();
        view.setSuggestionId(String.valueOf(suggestionId));
        view.setSuggestionCode(suggestionCodeOf(suggestionId));
        view.setStatus(STATUS_PENDING);
        view.setChangeType(changeType);
        view.setTargetType(targetType);
        view.setTargetId(targetId == null ? null : String.valueOf(targetId));
        return view;
    }

    /**
     * 创建课程更新建议（创建即提交→PENDING）并写入全部变更项（POST /course-updates，T141/T142）。
     *
     * @return 建议 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public long createSuggestion(Long userId, List<CourseUpdateItemRequest> items) {
        courseUpdateSuggestionMapper.insertSuggestion(STATUS_PENDING, userId);
        long suggestionId = courseUpdateSuggestionMapper.selectLastInsertId();
        courseUpdateSuggestionMapper.updateSuggestionCode(suggestionId, suggestionCodeOf(suggestionId));
        for (CourseUpdateItemRequest item : items) {
            courseUpdateSuggestionMapper.insertItem(suggestionId, item.getChangeType(), item.getTargetType(),
                    parseTargetId(item.getTargetId()), toJson(item.getChangePayload()));
        }
        return suggestionId;
    }

    /** 建议编码（uk_update_suggestion_code，确定性派生 CUS-{id}）。 */
    private static String suggestionCodeOf(long suggestionId) {
        return "CUS-" + suggestionId;
    }

    /** targetId 逻辑引用（修改时定位对象；INSERT 为空）。 */
    private static Long parseTargetId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("targetId 必须为数字 ID：" + raw, e);
        }
    }

    /** 重复提交判定（plan.md#3.6）：已有 PENDING INSERT 建议且标识字段全部一致。 */
    public boolean hasPendingInsertConflict(String targetType, Map<String, Object> identifyingKey) {
        for (Map<String, Object> row : courseUpdateSuggestionMapper.findPendingInsertPayloads(targetType)) {
            Map<String, Object> payload = parsePayload(String.valueOf(row.get("change_payload")));
            if (matches(payload, identifyingKey)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(Map<String, Object> payload, Map<String, Object> identifyingKey) {
        for (Map.Entry<String, Object> entry : identifyingKey.entrySet()) {
            Object expected = entry.getValue();
            if (expected == null) {
                continue;
            }
            if (!String.valueOf(expected).equals(String.valueOf(payload.get(entry.getKey())))) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> parsePayload(String json) {
        try {
            return OBJECT_MAPPER.readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("课程更新变更内容 JSON 解析失败：" + json, e);
        }
    }

    private static String toJson(Map<String, Object> changePayload) {
        try {
            return OBJECT_MAPPER.writeValueAsString(changePayload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("课程更新变更内容序列化失败", e);
        }
    }
}
