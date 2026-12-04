package com.jLu.support;

// Implements: [REQ-09][AC-11] tasks.md T117 — 固定分析报告模板渲染测试（红→绿 TDD）
// spec.md#REQ-09：使用固定分析报告模板导出 Word 或 PDF；
// spec.md 术语表"固定分析报告模板"：封面（报告标题、年份、编制单位、密级标识）、
// 元信息（版本、发布编号、摘要、覆盖范围、生成时间、评审状态）、建设成效指标卡
// （年度汇总报告、建议采纳执行率、课程更新完成率）、年度关键结论列表
// （编号、结论标题、核心指标值、趋势标注、说明）——章节结构逐一断言（T117 完成判据）。
// plan.md#B-05（已裁决）："实践项目成果"指标已裁决移除，模板与产出中不得出现。
// 用户裁决（2026-12-03）：建议采纳执行率/课程更新完成率属课程域指标、暂无内部端点，
// 缺数据留空并显式标注"暂无数据（课程域指标未接入）"，严禁伪造数值。
// 统计口径（与实现一致）：百分数 "12.34%"（HALF_UP 2位+%）；PP "+5.00个百分点"；
// 零基期 comparisonAvailable=false 不给 rate（REQ-17/AC-22/INV-13）。
import com.jLu.service.support.ReportTemplateRenderer;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReportTemplateRendererTest {

    private final ReportTemplateRenderer renderer = new ReportTemplateRenderer();

    // ================= 四章节结构（AC-11 对照术语表"固定分析报告模板"） =================

    @Test
    @DisplayName("[AC-11] Word 产出固定四章节，术语表字段逐一渲染；B-05 已移除的\"实践项目成果\"不得出现")
    void renderDocx_shouldRenderFourChapters_withAllGlossaryFields() throws Exception {
        byte[] docx = renderer.renderDocx(fullReport());
        String text = docxText(docx);

        // 章节一：封面（报告标题、年份、编制单位、密级标识）
        assertThat(text).contains("封面");
        assertThat(text).contains("报告标题：人才智库系统产业数据分析年度报告");
        assertThat(text).contains("年份：2026");
        assertThat(text).contains("编制单位：人才智库系统数据服务");
        assertThat(text).contains("密级标识：内部资料");
        // 章节二：元信息（版本、发布编号、摘要、覆盖范围、生成时间、评审状态）
        assertThat(text).contains("元信息");
        assertThat(text).contains("版本：V1.0");
        assertThat(text).contains("发布编号：REP-20261204100000");
        assertThat(text).contains("摘要：");
        assertThat(text).contains("覆盖范围：");
        assertThat(text).contains("生成时间：2026-12-04 10:00:00");
        assertThat(text).contains("评审状态：待评审");
        // 章节三：建设成效指标卡（年度汇总报告、建议采纳执行率、课程更新完成率）
        assertThat(text).contains("建设成效指标卡");
        assertThat(text).contains("指标名称：年度汇总报告");
        assertThat(text).contains("指标名称：建议采纳执行率");
        assertThat(text).contains("指标名称：课程更新完成率");
        // 章节四：年度关键结论列表（编号、结论标题、核心指标值、趋势标注、说明）
        assertThat(text).contains("年度关键结论列表");
        assertThat(text).contains("编号：1");
        assertThat(text).contains("结论标题：岗位需求总量");
        assertThat(text).contains("核心指标值：3 条");
        assertThat(text).contains("趋势标注：同比 200.00%");
        assertThat(text).contains("说明：");
        // B-05 已裁决移除"实践项目成果"，不得出现
        assertThat(text).doesNotContain("实践项目成果");
    }

    @Test
    @DisplayName("[AC-11] Word/PDF 同一内容源（contentLines）：Word 段落与内容计划逐行一致，四章节完整")
    void renderDocx_paragraphs_shouldMatchSharedContentPlan() throws Exception {
        ReportTemplateRenderer.Report report = fullReport();
        List<String> plan = renderer.contentLines(report);
        String text = docxText(renderer.renderDocx(report));

        // Word 段落 = 共享内容计划（PDF 同源渲染，章节完整性由同一计划保证）
        assertThat(plan).containsExactly(text.split("\n"));
        assertThat(plan).contains("封面", "元信息", "建设成效指标卡", "年度关键结论列表");
        assertThat(plan).doesNotContain("实践项目成果");
    }

    // ================= 课程域指标缺数据：留空显式标注不伪造（用户裁决 2026-12-03） =================

    @Test
    @DisplayName("[REQ-09][B-05 用户裁决 2026-12-03] 课程域指标缺数据留空显式标注，不伪造数值")
    void render_shouldMarkCourseDomainIndicatorsUnavailable_withoutFabricatedValues() throws Exception {
        String text = docxText(renderer.renderDocx(fullReport()));

        assertThat(text).contains("指标名称：建议采纳执行率");
        assertThat(text).contains("指标名称：课程更新完成率");
        // 两张课程域指标卡取值均为显式留空标注（无任何伪造数值）
        assertThat(countOccurrences(text, "指标值：暂无数据（课程域指标未接入）")).isEqualTo(2);
    }

    // ================= 趋势标注与数值口径（REQ-17/AC-22/INV-13） =================

    @Test
    @DisplayName("[REQ-17][AC-22][INV-13] 零基期：趋势标注\"暂无对比\"，comparisonAvailable=false 不给 rate")
    void render_zeroBaselineTrend_shouldShowNoComparison_withoutRate() throws Exception {
        ReportTemplateRenderer.Report report = fullReport();
        report.getConclusions().get(0).setTrend(
                new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.RATE, null, false));
        report.getConclusions().get(1).setTrend(
                new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.PP, null, false));
        String text = docxText(renderer.renderDocx(report));

        assertThat(text).contains("趋势标注：暂无对比");
        // 不给 rate：不得出现任何同比数值
        assertThat(text).doesNotContain("同比");
    }

    @Test
    @DisplayName("[REQ-17] 数值口径：百分数 HALF_UP 2位+%；PP 带符号 2 位小数+个百分点")
    void format_shouldUseHalfUpTwoDecimals_percentAndPercentagePoint() {
        // 百分数 "12.34%"（HALF_UP 2位+%）
        assertThat(ReportTemplateRenderer.formatPercent(12.34)).isEqualTo("12.34%");
        assertThat(ReportTemplateRenderer.formatPercent(2.675)).isEqualTo("2.68%");
        // PP "+5.00个百分点"（带符号两位小数）
        assertThat(ReportTemplateRenderer.formatPercentagePoint(5.0)).isEqualTo("+5.00个百分点");
        assertThat(ReportTemplateRenderer.formatPercentagePoint(-3.5)).isEqualTo("-3.50个百分点");
    }

    // ================= 无匹配数据：显式标注不伪造（REQ-09 异常场景） =================

    @Test
    @DisplayName("[REQ-09] 无匹配数据：显式标注\"无匹配数据\"，不得伪造结论与数值")
    void render_noData_shouldShowExplicitMarker_notFabricateResults() throws Exception {
        ReportTemplateRenderer.Report report = fullReport();
        report.getConclusions().clear();
        String text = docxText(renderer.renderDocx(report));

        assertThat(text).contains("无匹配数据（所选范围内无有效正式数据）");
        assertThat(text).doesNotContain("结论标题：");
        assertThat(text).doesNotContain("实践项目成果");
    }

    // ================= PDF 产出（AC-11：Word/PDF 均产出完整四章节） =================

    @Test
    @DisplayName("[AC-11] PDF 产出合法文档且固定四章节可断言（与 Word 同一内容源）")
    void renderPdf_shouldProduceValidPdf_withFourChapters() {
        ReportTemplateRenderer.Report report = fullReport();
        byte[] pdf = renderer.renderPdf(report);

        // PDF 结构合法性
        assertThat(new String(pdf, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        assertThat(raw).contains("%%EOF");
        // 四章节完整：章节标题写入 PDF 文档对象（书签/文档信息），可回读断言
        for (String chapter : Arrays.asList("封面", "元信息", "建设成效指标卡", "年度关键结论列表")) {
            assertThat(pdfContains(pdf, chapter))
                    .as("PDF 必须包含固定章节：%s", chapter).isTrue();
        }
        // B-05 已移除指标不得出现
        assertThat(pdfContains(pdf, "实践项目成果")).isFalse();
    }

    // ================= 夹具与工具 =================

    /** 完整报告夹具：数值取测试口径样例（3 条记录、同比 1→3 = +200.00%）。 */
    private ReportTemplateRenderer.Report fullReport() {
        ReportTemplateRenderer.Report report = new ReportTemplateRenderer.Report();
        report.setTitle("人才智库系统产业数据分析年度报告");
        report.setYear("2026");
        report.setOrganization("人才智库系统数据服务");
        report.setClassification("内部资料");
        report.setVersion("V1.0");
        report.setPublishNo("REP-20261204100000");
        report.setSummary("本报告取自以往全部导入数据汇总，共 3 条有效正式岗位需求记录（可按查询条件收窄）。");
        report.setCoverage("时间：2026-03-01 至 2026-03-31");
        report.setGeneratedAt("2026-12-04 10:00:00");
        report.setReviewStatus("待评审");
        report.setAnnualSummaryReport(new ReportTemplateRenderer.IndicatorCard(
                "年度汇总报告", "岗位需求 3 条、企业 2 家、城市 1 个",
                "数据来源：以往全部导入数据汇总，可按查询条件收窄（AC-11）"));
        report.setSuggestionAdoptionRate(new ReportTemplateRenderer.IndicatorCard(
                "建议采纳执行率", ReportTemplateRenderer.COURSE_DOMAIN_UNAVAILABLE,
                "课程域指标暂无内部端点，按用户裁决（2026-12-03）留空标注，不伪造数值"));
        report.setCourseUpdateCompletionRate(new ReportTemplateRenderer.IndicatorCard(
                "课程更新完成率", ReportTemplateRenderer.COURSE_DOMAIN_UNAVAILABLE,
                "课程域指标暂无内部端点，按用户裁决（2026-12-03）留空标注，不伪造数值"));
        List<ReportTemplateRenderer.KeyConclusion> conclusions =
                new ArrayList<ReportTemplateRenderer.KeyConclusion>();
        conclusions.add(new ReportTemplateRenderer.KeyConclusion("1", "岗位需求总量", "3 条",
                new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.RATE, 200.0, true),
                "有效正式岗位需求记录数（INV-01 排除重复、废弃与未发布记录）"));
        conclusions.add(new ReportTemplateRenderer.KeyConclusion("2", "软件相关岗位占比", "66.67%",
                new ReportTemplateRenderer.Trend(ReportTemplateRenderer.Trend.Kind.PP, -33.33, true),
                "软件研发、数据与 AI、测试运维三类并集 ÷ 全部岗位需求"));
        report.setConclusions(conclusions);
        return report;
    }

    /** 提取 Word 正文（段落文本以 \n 连接）。 */
    private static String docxText(byte[] docx) throws Exception {
        List<String> lines = new ArrayList<String>();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docx))) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                lines.add(paragraph.getText());
            }
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                text.append('\n');
            }
            text.append(lines.get(i));
        }
        return text.toString();
    }

    /**
     * PDF 字节中是否出现给定文本（OpenPDF PdfString 输出形式不唯一：UTF-16BE 带 BOM 的
     * 转义字面串 / 十六进制串 / UTF-8 原始字节；转义规则同 PdfContentByte.escapeString，
     * "(" ")" "\" CR LF 带反斜杠转义——如"封面"含 0x5C 必须按转义形探测）。
     */
    private static boolean pdfContains(byte[] pdf, String text) {
        byte[] utf16 = utf16beWithBom(text);
        if (indexOf(pdf, utf16) >= 0 || indexOf(pdf, escapedLikePdfString(utf16)) >= 0) {
            return true;
        }
        String hex = hex(utf16);
        byte[] hexLower = hex.getBytes(StandardCharsets.ISO_8859_1);
        byte[] hexUpper = hex.toUpperCase().getBytes(StandardCharsets.ISO_8859_1);
        return indexOf(pdf, hexLower) >= 0
                || indexOf(pdf, hexUpper) >= 0
                || indexOf(pdf, text.getBytes(StandardCharsets.UTF_8)) >= 0;
    }

    /** 按 PDF 字面串转义规则（escapeString）转义：( ) \ CR LF 加反斜杠前缀。 */
    private static byte[] escapedLikePdfString(byte[] bytes) {
        List<Byte> out = new ArrayList<Byte>();
        for (byte b : bytes) {
            if (b == 0x28 || b == 0x29 || b == 0x5C) {
                out.add((byte) 0x5C);
                out.add(b);
            } else if (b == 0x0D) {
                out.add((byte) 0x5C);
                out.add((byte) 'r');
            } else if (b == 0x0A) {
                out.add((byte) 0x5C);
                out.add((byte) 'n');
            } else {
                out.add(b);
            }
        }
        byte[] result = new byte[out.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = out.get(i);
        }
        return result;
    }

    private static byte[] utf16beWithBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_16BE);
        byte[] out = new byte[body.length + 2];
        out[0] = (byte) 0xFE;
        out[1] = (byte) 0xFF;
        System.arraycopy(body, 0, out, 2, body.length);
        return out;
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return i;
            }
        }
        return -1;
    }

    private static int countOccurrences(String text, String part) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(part, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + part.length();
        }
    }
}
