package com.jLu.dto;

// Implements: [AC-19][REQ-14] tasks.md T111/T112 — 软件岗位 AI 协同占比环形图视图
// 契约样例 contracts/ai-collaboration-ring.sample.json（tasks.md §1.4）。
// spec.md 术语表口径：软件岗位 AI 协同占比（环形图）=当期 AI 协同类软件岗位数 ÷ 当期全部软件岗位需求数量
// （分子=AI 协同且软件相关、分母=全部软件相关岗位，与指标卡"分母=全部岗位"口径隔离，INV-14）；
// 其他岗位不计入该图（AC-19）；JD 信息不足判断不出按非协同计；分母 0 → ratio=null
// （无匹配数据不算 0%，前端空态）。ratio 为百分数字符串（HALF_UP 两位+%）。
public class AiCollaborationRingView {

    private long collaborativeCount;
    private long nonCollaborativeCount;
    private String ratio;

    public long getCollaborativeCount() { return collaborativeCount; }
    public void setCollaborativeCount(long collaborativeCount) { this.collaborativeCount = collaborativeCount; }

    public long getNonCollaborativeCount() { return nonCollaborativeCount; }
    public void setNonCollaborativeCount(long nonCollaborativeCount) { this.nonCollaborativeCount = nonCollaborativeCount; }

    public String getRatio() { return ratio; }
    public void setRatio(String ratio) { this.ratio = ratio; }
}
