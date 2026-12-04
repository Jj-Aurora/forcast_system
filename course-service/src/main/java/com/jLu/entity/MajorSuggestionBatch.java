package com.jLu.entity;

// Implements: [REQ-24] tasks.md T037 — 建议生成批次
// db-design.md#ENTITY-29 major_suggestion_batch
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 专业调整建议生成批次（一轮 AI 生成 = 一批次）。
 * <p>
 * 一次生成的参数独立成表：目标课程体系（学年 + 版本号）、
 * 分析依据周期、建议范围（可多选）、补充说明。
 * 批次 1:N 建议（REL-19）。
 */
public final class MajorSuggestionBatch {

    private final String curriculumYear;
    private final String curriculumVersion;
    private final List<RecommendedType> scope;
    private final String supplement;
    private final LocalDateTime generatedAt;

    private MajorSuggestionBatch(String curriculumYear, String curriculumVersion,
                                  List<RecommendedType> scope, String supplement,
                                  LocalDateTime generatedAt) {
        if (curriculumYear == null) throw new IllegalArgumentException("curriculumYear must not be null");
        if (curriculumVersion == null) throw new IllegalArgumentException("curriculumVersion must not be null");
        if (scope == null) throw new IllegalArgumentException("scope must not be null");
        if (generatedAt == null) throw new IllegalArgumentException("generatedAt must not be null");

        this.curriculumYear = curriculumYear;
        this.curriculumVersion = curriculumVersion;
        this.scope = Collections.unmodifiableList(new java.util.ArrayList<>(scope));
        this.supplement = supplement;
        this.generatedAt = generatedAt;

        if (curriculumYear.trim().isEmpty()) {
            throw new IllegalArgumentException("curriculumYear must not be blank");
        }
        if (curriculumVersion.trim().isEmpty()) {
            throw new IllegalArgumentException("curriculumVersion must not be blank");
        }
        if (this.scope.isEmpty()) {
            throw new IllegalArgumentException("scope must not be empty");
        }
    }

    /** 创建批次（领域工厂方法）。 */
    public static MajorSuggestionBatch create(String curriculumYear, String curriculumVersion,
                                               List<RecommendedType> scope, String supplement,
                                               Clock clock) {
        return new MajorSuggestionBatch(curriculumYear, curriculumVersion,
            scope, supplement, LocalDateTime.now(clock));
    }

    public String curriculumYear()       { return curriculumYear; }
    public String curriculumVersion()     { return curriculumVersion; }
    public List<RecommendedType> scope()  { return scope; }
    public String supplement()            { return supplement; }
    public LocalDateTime generatedAt()    { return generatedAt; }
}
