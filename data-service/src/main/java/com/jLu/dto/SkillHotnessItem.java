package com.jLu.dto;

// Implements: [REQ-12][AC-17] tasks.md T107/T108 — plan.md#3.5 SkillHotnessItem 契约
// （契约样例 contracts/skill-hotness-item.sample.json，前端类型唯一事实来源，tasks.md §1.4）。
// 各因子得分为 0-100 归一化得分（非百分比，格式=HALF_UP 两位小数字符串，自裁不带 %）；
// salaryPremiumScore 可空（无可用薪资时不计算薪资因子，AC-17）；salaryFactorAvailable=false 且
// comparabilityWeak=true 表示评分口径不同、可比性较弱。评分由 SkillHotnessCalculator/Service 出数（INV-13）。
public class SkillHotnessItem {

    private String tagId;
    private String tagName;
    private String frequencyScore;
    private String salaryPremiumScore;
    private String growthScore;
    private String score;
    private boolean salaryFactorAvailable;
    private boolean comparabilityWeak;

    public String getTagId() { return tagId; }
    public void setTagId(String tagId) { this.tagId = tagId; }

    public String getTagName() { return tagName; }
    public void setTagName(String tagName) { this.tagName = tagName; }

    public String getFrequencyScore() { return frequencyScore; }
    public void setFrequencyScore(String frequencyScore) { this.frequencyScore = frequencyScore; }

    public String getSalaryPremiumScore() { return salaryPremiumScore; }
    public void setSalaryPremiumScore(String salaryPremiumScore) { this.salaryPremiumScore = salaryPremiumScore; }

    public String getGrowthScore() { return growthScore; }
    public void setGrowthScore(String growthScore) { this.growthScore = growthScore; }

    public String getScore() { return score; }
    public void setScore(String score) { this.score = score; }

    public boolean getSalaryFactorAvailable() { return salaryFactorAvailable; }
    public void setSalaryFactorAvailable(boolean salaryFactorAvailable) { this.salaryFactorAvailable = salaryFactorAvailable; }

    public boolean getComparabilityWeak() { return comparabilityWeak; }
    public void setComparabilityWeak(boolean comparabilityWeak) { this.comparabilityWeak = comparabilityWeak; }
}
