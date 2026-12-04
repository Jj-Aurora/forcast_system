package com.jLu.dto;

// Implements: [REQ-31] tasks.md T149 — plan.md#3.5 ModelUsage 契约（模型用量=大模型套餐余量，8 字段）
// spec.md#术语表"模型用量"：套餐标识、计费周期起止、周期积分总额度、已用积分、剩余积分、是否自动续费、是否启用 MiMo Claw。
// 不落库、不建表、不缓存（db-design.md#数据生命周期管理），仅作实时透传视图；
// 展示值以大模型平台返回为准，不重算、不修改（spec.md#REQ-31）。
public class ModelUsage {

    private String planCode;        // 套餐标识
    private String periodStart;     // 计费周期开始（UTC，YYYY-MM-DD HH:mm:ss）
    private String periodEnd;       // 计费周期结束（UTC，YYYY-MM-DD HH:mm:ss）
    private long totalCredits;      // 周期积分总额度（含补偿积分）
    private long usedCredits;       // 周期已用积分
    private long remainingCredits;  // 周期剩余积分（套餐余量接口返回原值透传，不重算）
    private boolean autoRenew;      // 是否开启自动续费
    private boolean clawEnabled;    // 是否启用 MiMo Claw

    public String getPlanCode() {
        return planCode;
    }

    public void setPlanCode(String planCode) {
        this.planCode = planCode;
    }

    public String getPeriodStart() {
        return periodStart;
    }

    public void setPeriodStart(String periodStart) {
        this.periodStart = periodStart;
    }

    public String getPeriodEnd() {
        return periodEnd;
    }

    public void setPeriodEnd(String periodEnd) {
        this.periodEnd = periodEnd;
    }

    public long getTotalCredits() {
        return totalCredits;
    }

    public void setTotalCredits(long totalCredits) {
        this.totalCredits = totalCredits;
    }

    public long getUsedCredits() {
        return usedCredits;
    }

    public void setUsedCredits(long usedCredits) {
        this.usedCredits = usedCredits;
    }

    public long getRemainingCredits() {
        return remainingCredits;
    }

    public void setRemainingCredits(long remainingCredits) {
        this.remainingCredits = remainingCredits;
    }

    public boolean isAutoRenew() {
        return autoRenew;
    }

    public void setAutoRenew(boolean autoRenew) {
        this.autoRenew = autoRenew;
    }

    public boolean isClawEnabled() {
        return clawEnabled;
    }

    public void setClawEnabled(boolean clawEnabled) {
        this.clawEnabled = clawEnabled;
    }
}
