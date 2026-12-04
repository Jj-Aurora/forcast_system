package com.jLu.dto;

// Implements: [REQ-10] tasks.md T123/T124 — plan.md#3.3 Excel 批量维护目标企业返回（保存结果、失败明细）
// 成功/失败明细逐行给出原因（spec.md#外部约束 7）：失败明细含 Excel 行号与原因，不吞错。
import java.util.ArrayList;
import java.util.List;

/** 目标企业 Excel 批量导入结果。 */
public class TargetEnterpriseImportResult {

    /** 解析到的数据行数（不含表头） */
    private int total;
    private int successCount;
    private int failureCount;
    /** 成功保存的目标企业 */
    private List<TargetEnterpriseView> successes = new ArrayList<TargetEnterpriseView>();
    /** 失败明细（逐行给出原因） */
    private List<Failure> failures = new ArrayList<Failure>();

    public int getTotal() { return total; }
    public void setTotal(int total) { this.total = total; }

    public int getSuccessCount() { return successCount; }
    public void setSuccessCount(int successCount) { this.successCount = successCount; }

    public int getFailureCount() { return failureCount; }
    public void setFailureCount(int failureCount) { this.failureCount = failureCount; }

    public List<TargetEnterpriseView> getSuccesses() { return successes; }
    public void setSuccesses(List<TargetEnterpriseView> successes) { this.successes = successes; }

    public List<Failure> getFailures() { return failures; }
    public void setFailures(List<Failure> failures) { this.failures = failures; }

    /** 单行失败明细：Excel 行号、企业名称、失败原因。 */
    public static class Failure {
        private int row;
        private String enterpriseName;
        private String reason;

        public Failure() {
        }

        public Failure(int row, String enterpriseName, String reason) {
            this.row = row;
            this.enterpriseName = enterpriseName;
            this.reason = reason;
        }

        public int getRow() { return row; }
        public void setRow(int row) { this.row = row; }

        public String getEnterpriseName() { return enterpriseName; }
        public void setEnterpriseName(String enterpriseName) { this.enterpriseName = enterpriseName; }

        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }
}
