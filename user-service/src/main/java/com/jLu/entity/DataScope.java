package com.jLu.entity;

// Implements: [REQ-02][INV-05] tasks.md T045 — 数据范围策略
// spec.md#REQ-02、INV-05（服务端强制执行，隐藏按钮不作为权限依据）
/**
 * 数据范围策略枚举（固定 4 种）。
 *
 * 说明：
 *   - GLOBAL：全校范围（专业负责人）
 *   - DEPARTMENT：本部门
 *   - PERSONAL：仅本人
 *   - CUSTOM：自定义（管理员可配置）
 */
public enum DataScope {

    /** 全校范围 */
    GLOBAL("GLOBAL", "全校范围"),
    /** 本部门 */
    DEPARTMENT("DEPARTMENT", "本部门"),
    /** 仅本人 */
    PERSONAL("PERSONAL", "仅本人"),
    /** 自定义（管理员配置） */
    CUSTOM("CUSTOM", "自定义");

    private final String code;
    private final String displayName;

    DataScope(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode()        { return code; }
    public String getDisplayName() { return displayName; }
}
