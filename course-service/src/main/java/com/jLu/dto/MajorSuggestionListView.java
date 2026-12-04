package com.jLu.dto;

// Implements: [REQ-25][AC-31] tasks.md T139 — 专业调整建议列表视图（plan.md#3.3：建议页、评审进度）
// reviewProgress=本轮（本批次）评审进度：待更新/已生效/不采纳三态计数（spec.md#REQ-25）。
import java.util.ArrayList;
import java.util.List;

/** 专业调整建议列表（条目 + 本轮评审进度）。 */
public class MajorSuggestionListView {

    private List<MajorSuggestionView> items = new ArrayList<MajorSuggestionView>();
    private ReviewProgress reviewProgress = new ReviewProgress();

    public List<MajorSuggestionView> getItems() { return items; }
    public void setItems(List<MajorSuggestionView> items) { this.items = items; }

    public ReviewProgress getReviewProgress() { return reviewProgress; }
    public void setReviewProgress(ReviewProgress reviewProgress) { this.reviewProgress = reviewProgress; }

    /** 本轮评审进度（本批次建议状态分布计数）。 */
    public static class ReviewProgress {

        private int pendingUpdate;
        private int effective;
        private int notAdopted;

        public int getPendingUpdate() { return pendingUpdate; }
        public void setPendingUpdate(int pendingUpdate) { this.pendingUpdate = pendingUpdate; }

        public int getEffective() { return effective; }
        public void setEffective(int effective) { this.effective = effective; }

        public int getNotAdopted() { return notAdopted; }
        public void setNotAdopted(int notAdopted) { this.notAdopted = notAdopted; }
    }
}
