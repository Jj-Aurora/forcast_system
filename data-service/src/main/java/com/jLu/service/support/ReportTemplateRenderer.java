package com.jLu.service.support;

// Implements: [REQ-09][AC-11] tasks.md T118 — 固定分析报告模板渲染器（plan.md#2.5 ReportTemplateRenderer）
// spec.md 术语表"固定分析报告模板"（B-05 已裁决）：固定四章节缺一不可：
//   1. 封面（报告标题、年份、编制单位、密级标识）
//   2. 元信息（版本、发布编号、摘要、覆盖范围、生成时间、评审状态）
//   3. 建设成效指标卡（年度汇总报告、建议采纳执行率、课程更新完成率）
//   4. 年度关键结论列表（编号、结论标题、核心指标值、趋势标注、说明）
// "实践项目成果"指标已裁决移除（plan.md#B-05），模板与产出中不得出现。
// 模板章节缺数据时显式留空并标注，不伪造数值（plan.md#2.5）：
//   课程域指标缺数据 → "暂无数据（课程域指标未接入）"（用户裁决 2026-12-03，严禁新增端点/伪造数值）；
//   无匹配数据 → "无匹配数据（所选范围内无有效正式数据）"（spec.md#REQ-09 不得伪造结果）。
// 数值口径（与调用方一致）：百分数 "12.34%"（HALF_UP 2位+%）；PP "+5.00个百分点"（带符号两位小数）；
// 零基期 comparisonAvailable=false 不给 rate，渲染为"暂无对比"（REQ-17/AC-22/INV-13）。
// Word（POI XWPF）与 PDF（OpenPDF 1.3.x，内置 STSong-Light/UniGB-UCS2-H 中文字体）共用
// contentLines 单一内容源，保证两格式章节完整一致；PDF 章节标题写入书签可回读断言。
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfDestination;
import com.lowagie.text.pdf.PdfOutline;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 固定分析报告模板渲染器（纯组件：报告模型 → Word/PDF 文档字节）。 */
public final class ReportTemplateRenderer {

    /** 固定四章节标题（spec.md 术语表"固定分析报告模板"，缺一不可）。 */
    private static final List<String> CHAPTERS =
            Arrays.asList("封面", "元信息", "建设成效指标卡", "年度关键结论列表");

    /** 课程域指标缺数据标注（用户裁决 2026-12-03：课程域指标未接入，留空显式标注）。 */
    public static final String COURSE_DOMAIN_UNAVAILABLE = "暂无数据（课程域指标未接入）";

    /** 无匹配数据标注（spec.md#REQ-09：无结果时明确显示，不得伪造结果）。 */
    public static final String NO_MATCHED_DATA = "无匹配数据（所选范围内无有效正式数据）";

    // ================= 渲染内容（Word/PDF 单一内容源） =================

    /** 报告内容计划：逐行文本（章节标题 + 术语表字段行），docx/pdf 同源渲染。 */
    public List<String> contentLines(Report report) {
        List<String> lines = new ArrayList<String>();
        lines.add("封面");
        lines.add("报告标题：" + report.getTitle());
        lines.add("年份：" + report.getYear());
        lines.add("编制单位：" + report.getOrganization());
        lines.add("密级标识：" + report.getClassification());
        lines.add("元信息");
        lines.add("版本：" + report.getVersion());
        lines.add("发布编号：" + report.getPublishNo());
        lines.add("摘要：" + report.getSummary());
        lines.add("覆盖范围：" + report.getCoverage());
        lines.add("生成时间：" + report.getGeneratedAt());
        lines.add("评审状态：" + report.getReviewStatus());
        lines.add("建设成效指标卡");
        addCard(lines, report.getAnnualSummaryReport());
        addCard(lines, report.getSuggestionAdoptionRate());
        addCard(lines, report.getCourseUpdateCompletionRate());
        lines.add("年度关键结论列表");
        if (report.getConclusions() == null || report.getConclusions().isEmpty()) {
            lines.add(NO_MATCHED_DATA);
        } else {
            for (KeyConclusion conclusion : report.getConclusions()) {
                lines.add("编号：" + conclusion.getNo());
                lines.add("结论标题：" + conclusion.getTitle());
                lines.add("核心指标值：" + conclusion.getCoreValue());
                lines.add("趋势标注：" + trendText(conclusion.getTrend()));
                lines.add("说明：" + conclusion.getNote());
            }
        }
        return lines;
    }

    private static void addCard(List<String> lines, IndicatorCard card) {
        lines.add("指标名称：" + card.getName());
        lines.add("指标值：" + card.getValue());
        lines.add("说明：" + card.getNote());
    }

    /** 趋势标注：可用时"同比 + 数值"（RATE 百分数 / PP 百分点），零基期或不可比 → "暂无对比"（不给 rate）。 */
    private static String trendText(Trend trend) {
        if (trend == null || !trend.isComparisonAvailable() || trend.getValue() == null) {
            return "暂无对比";
        }
        String value = trend.getKind() == Trend.Kind.PP
                ? formatPercentagePoint(trend.getValue()) : formatPercent(trend.getValue());
        return "同比 " + value;
    }

    // ================= Word（POI XWPF） =================

    /** 渲染 Word 文档（.docx）；渲染失败显式抛出，不产出残缺文档（REQ-09/REQ-30）。 */
    public byte[] renderDocx(Report report) {
        try (XWPFDocument document = new XWPFDocument()) {
            for (String line : contentLines(report)) {
                XWPFParagraph paragraph = document.createParagraph();
                XWPFRun run = paragraph.createRun();
                run.setText(line);
                run.setBold(CHAPTERS.contains(line));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Word 报告渲染失败：" + e.getMessage(), e);
        }
    }

    // ================= PDF（OpenPDF） =================

    /** 渲染 PDF 文档（.pdf，内置中文 CID 字体）；渲染失败显式抛出，不产出残缺文档（REQ-09/REQ-30）。 */
    public byte[] renderPdf(Report report) {
        try {
            BaseFont chinese = BaseFont.createFont("STSong-Light", "UniGB-UCS2-H", BaseFont.NOT_EMBEDDED);
            Font body = new Font(chinese, 12, Font.NORMAL);
            Font heading = new Font(chinese, 14, Font.NORMAL);
            Document document = new Document(PageSize.A4);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(document, out);
            document.open();
            for (String line : contentLines(report)) {
                document.add(new Paragraph(line, CHAPTERS.contains(line) ? heading : body));
                if (CHAPTERS.contains(line)) {
                    // 章节书签（固定四章节导航，同时可回读断言章节存在）
                    new PdfOutline(writer.getRootOutline(),
                            new PdfDestination(PdfDestination.XYZ, -1, -1, 0), line);
                }
            }
            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("PDF 报告渲染失败：" + e.getMessage(), e);
        }
    }

    // ================= 数值口径（HALF_UP 2 位；与调用方一致） =================

    /** 百分数口径："12.34%"（HALF_UP 2位+%）。 */
    public static String formatPercent(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** 百分点口径："+5.00个百分点"（带符号两位小数，HALF_UP）。 */
    public static String formatPercentagePoint(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
        return (rounded.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "") + rounded.toPlainString() + "个百分点";
    }

    // ================= 报告模型（固定模板输入） =================

    /** 报告模型：固定四章节输入（模板字段见 spec.md 术语表"固定分析报告模板"）。 */
    public static final class Report {

        // 封面
        private String title;
        private String year;
        private String organization;
        private String classification;
        // 元信息
        private String version;
        private String publishNo;
        private String summary;
        private String coverage;
        private String generatedAt;
        private String reviewStatus;
        // 建设成效指标卡
        private IndicatorCard annualSummaryReport;
        private IndicatorCard suggestionAdoptionRate;
        private IndicatorCard courseUpdateCompletionRate;
        // 年度关键结论列表
        private List<KeyConclusion> conclusions = new ArrayList<KeyConclusion>();

        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }

        public String getYear() { return year; }
        public void setYear(String year) { this.year = year; }

        public String getOrganization() { return organization; }
        public void setOrganization(String organization) { this.organization = organization; }

        public String getClassification() { return classification; }
        public void setClassification(String classification) { this.classification = classification; }

        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }

        public String getPublishNo() { return publishNo; }
        public void setPublishNo(String publishNo) { this.publishNo = publishNo; }

        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }

        public String getCoverage() { return coverage; }
        public void setCoverage(String coverage) { this.coverage = coverage; }

        public String getGeneratedAt() { return generatedAt; }
        public void setGeneratedAt(String generatedAt) { this.generatedAt = generatedAt; }

        public String getReviewStatus() { return reviewStatus; }
        public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }

        public IndicatorCard getAnnualSummaryReport() { return annualSummaryReport; }
        public void setAnnualSummaryReport(IndicatorCard annualSummaryReport) {
            this.annualSummaryReport = annualSummaryReport;
        }

        public IndicatorCard getSuggestionAdoptionRate() { return suggestionAdoptionRate; }
        public void setSuggestionAdoptionRate(IndicatorCard suggestionAdoptionRate) {
            this.suggestionAdoptionRate = suggestionAdoptionRate;
        }

        public IndicatorCard getCourseUpdateCompletionRate() { return courseUpdateCompletionRate; }
        public void setCourseUpdateCompletionRate(IndicatorCard courseUpdateCompletionRate) {
            this.courseUpdateCompletionRate = courseUpdateCompletionRate;
        }

        public List<KeyConclusion> getConclusions() { return conclusions; }
        public void setConclusions(List<KeyConclusion> conclusions) { this.conclusions = conclusions; }
    }

    /** 建设成效指标卡（指标名称、指标值、说明）。 */
    public static final class IndicatorCard {

        private final String name;
        private final String value;
        private final String note;

        public IndicatorCard(String name, String value, String note) {
            this.name = name;
            this.value = value;
            this.note = note;
        }

        public String getName() { return name; }
        public String getValue() { return value; }
        public String getNote() { return note; }
    }

    /** 年度关键结论（编号、结论标题、核心指标值、趋势标注、说明）。 */
    public static final class KeyConclusion {

        private final String no;
        private final String title;
        private final String coreValue;
        private final String note;
        private Trend trend;

        public KeyConclusion(String no, String title, String coreValue, Trend trend, String note) {
            this.no = no;
            this.title = title;
            this.coreValue = coreValue;
            this.trend = trend;
            this.note = note;
        }

        public String getNo() { return no; }
        public String getTitle() { return title; }
        public String getCoreValue() { return coreValue; }
        public String getNote() { return note; }

        public Trend getTrend() { return trend; }
        public void setTrend(Trend trend) { this.trend = trend; }
    }

    /** 趋势标注值：RATE=同比百分比、PP=同比百分点；零基期 comparisonAvailable=false 不给 rate。 */
    public static final class Trend {

        public enum Kind { RATE, PP }

        private final Kind kind;
        private final Double value;
        private final boolean comparisonAvailable;

        public Trend(Kind kind, Double value, boolean comparisonAvailable) {
            this.kind = kind;
            this.value = value;
            this.comparisonAvailable = comparisonAvailable;
        }

        public Kind getKind() { return kind; }
        public Double getValue() { return value; }
        public boolean isComparisonAvailable() { return comparisonAvailable; }
    }
}
