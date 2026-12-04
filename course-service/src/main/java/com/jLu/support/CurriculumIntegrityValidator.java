package com.jLu.support;

// Implements: [REQ-21][REQ-22][INV-06] tasks.md T041 — 课程完整性校验器
// db-design.md#ENTITY-19/20/21/22、REL-13/14/15、INV-06
// 依赖注入：可注入 CourseRepository 或直接传入树结构（测试友好）

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 课程完整性校验器（纯业务组件，无 Spring 依赖）。
 *
 * 校验规则：
 *   1. 课程体系至少有 1 门课程
 *   2. 每门课程至少有 1 个模块
 *   3. 每个模块至少有 1 个技能知识点
 *   4. 每个知识点至少关联 1 个标准技能标签（INV-06）
 */
public final class CurriculumIntegrityValidator {

    private CurriculumIntegrityValidator() {
    }

    // ---------- 类型定义 ----------

    /** 课程树节点（通用：课程体系 / 课程 / 模块 / 知识点都用）。 */
    public static final class CurriculumNode {
        private final String code;
        private final List<CurriculumNode> children;
        /** 仅知识点有：关联的标准技能标签编码（db-design ENTITY-23）。 */
        private List<String> tagCodes = Collections.emptyList();

        public CurriculumNode(String code, List<CurriculumNode> children) {
            this.code = code;
            this.children = children == null ? Collections.emptyList() : children;
        }

        public String code()                       { return code; }
        public List<CurriculumNode> children()    { return children; }
        public List<String> tagCodes()             { return tagCodes; }
        public void setTagCodes(List<String> tagCodes) {
            this.tagCodes = tagCodes == null ? Collections.emptyList() : tagCodes;
        }
        public boolean isLeaf() { return children.isEmpty(); }
    }

    /** 缺陷类型枚举。 */
    public enum DefectType {
        /** 课程体系下课程数为 0 */
        EMPTY_COURSES,
        /** 课程下模块数为 0 */
        EMPTY_MODULES,
        /** 模块下知识点数为 0 */
        EMPTY_POINTS,
        /** 知识点无关联标准技能标签（INV-06） */
        NO_TAG_MAPPING
    }

    /** 单条缺陷（不可变）。 */
    public static final class Defect {
        private final DefectType type;
        private final String nodeCode;

        public Defect(DefectType type, String nodeCode) {
            this.type = type;
            this.nodeCode = nodeCode;
        }

        public DefectType type()      { return type; }
        public String nodeCode()     { return nodeCode; }
    }

    /** 校验结果（不可变）。 */
    public static final class ValidationResult {
        private final boolean valid;
        private final List<Defect> defects;

        public ValidationResult(boolean valid, List<Defect> defects) {
            this.valid = valid;
            this.defects = Collections.unmodifiableList(defects == null
                ? Collections.emptyList() : defects);
        }

        public boolean isValid()          { return valid; }
        public List<Defect> defects()     { return defects; }
    }

    // ---------- 主校验方法 ----------

    /**
     * 校验课程完整性。
     *
     * @param root 课程体系根节点，包含层级：课程体系 → 课程 → 模块 → 知识点
     * @return 校验结果（不可变）
     * @throws IllegalArgumentException root 为 null
     */
    public static ValidationResult validate(CurriculumNode root) {
        if (root == null) {
            throw new IllegalArgumentException("curriculum root must not be null");
        }

        List<Defect> defects = new ArrayList<>();

        // 1. 课程体系 → 课程
        List<CurriculumNode> courses = root.children();
        if (courses.isEmpty()) {
            defects.add(new Defect(DefectType.EMPTY_COURSES, root.code()));
        }

        // 2. 课程 → 模块
        for (CurriculumNode course : courses) {
            List<CurriculumNode> modules = course.children();
            if (modules.isEmpty()) {
                defects.add(new Defect(DefectType.EMPTY_MODULES, course.code()));
                continue;  // 跳过更深层检查（没有模块就不会有知识点）
            }

            // 3. 模块 → 知识点
            for (CurriculumNode module : modules) {
                List<CurriculumNode> points = module.children();
                if (points.isEmpty()) {
                    defects.add(new Defect(DefectType.EMPTY_POINTS, module.code()));
                    continue;
                }

                // 4. 知识点 → 标签（INV-06）
                for (CurriculumNode point : points) {
                    if (point.tagCodes() == null || point.tagCodes().isEmpty()) {
                        defects.add(new Defect(DefectType.NO_TAG_MAPPING, point.code()));
                    }
                }
            }
        }

        return new ValidationResult(defects.isEmpty(), defects);
    }
}
