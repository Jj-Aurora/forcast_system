package com.jLu.service;

// Implements: [REQ-27][AC-13][INV-06] tasks.md T125 — 课程覆盖快照用例服务（plan.md#3.4 内部 API）
// 返回指定标准标签的课程覆盖快照与数据充分性；仅引用标准技能标签 ID（INV-06），不暴露数据库。
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.mapper.KnowledgePointTagRelMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** 课程覆盖快照服务（数据服务课程匹配/看板"课程未覆盖标签"输入）。 */
@Service
public class CourseCoverageService {

    private final KnowledgePointTagRelMapper knowledgePointTagRelMapper;

    public CourseCoverageService(KnowledgePointTagRelMapper knowledgePointTagRelMapper) {
        this.knowledgePointTagRelMapper = knowledgePointTagRelMapper;
    }

    /** 覆盖快照：coveredTagIds=被课程技能知识点关联的标签 ID；dataSufficient=课程知识技能点数据充分。 */
    public CourseCoverageSnapshot buildSnapshot(CourseCoverageRequest request) {
        if (request == null || request.getStandardTagIds() == null || request.getStandardTagIds().isEmpty()) {
            throw new IllegalArgumentException("standardTagIds 不能为空（plan.md#3.4 内部 API）");
        }
        List<Long> tagIds = new ArrayList<Long>();
        for (String tagId : request.getStandardTagIds()) {
            try {
                tagIds.add(Long.parseLong(tagId));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("standardTagIds 必须为数字 ID：" + tagId);
            }
        }
        CourseCoverageSnapshot snapshot = new CourseCoverageSnapshot();
        List<Long> covered = knowledgePointTagRelMapper.findCoveredTagIds(tagIds, request.getCurriculumId());
        List<String> coveredIds = new ArrayList<String>();
        for (Long id : covered) {
            coveredIds.add(String.valueOf(id));
        }
        snapshot.setCoveredTagIds(coveredIds);
        // 数据充分性（REQ-24/27）：课程无技能知识点时覆盖结论依据不足，显式标记不伪造
        snapshot.setDataSufficient(knowledgePointTagRelMapper.countKnowledgePoints() > 0);
        return snapshot;
    }
}
