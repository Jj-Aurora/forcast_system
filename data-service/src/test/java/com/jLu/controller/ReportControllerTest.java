package com.jLu.controller;

// Implements: [REQ-09][AC-11] tasks.md T117 — 报告生成 API 测试（红→绿 TDD）
// spec.md#REQ-09：数据分析员编制报告，固定分析报告模板导出 Word/PDF，内容取自以往全部导入数据
// 汇总、可按查询条件收窄；导出失败不得报告成功，无结果时明确显示无匹配数据、不得伪造结果。
// spec.md#AC-11：报告使用固定模板导出 Word 或 PDF，内容与所选范围一致，含四固定章节。
// plan.md#3.3：POST /reports（filter、format=docx/pdf）→ 文件流，400/403/422/500；
// 路由对齐项目 /api/v1 约定（同 DashboardController/AnalysisQueryController）。
// 权限（spec.md 用户与角色 + REQ-09）：报告编制=数据分析员职责；越权导出服务端 403（AC-03）；
// 未登录 401（INV-05）；SYSTEM_ADMIN 数据范围=系统配置数据 → 403（INV-15/16）。
// 失败显式（REQ-09/REQ-30 边界）：渲染/数据源失败 500、下游失败 502，ApiError 契约体（T406-⑧），不产出半截文档。
// 统计口径（实现与测试一致）：INV-01 正式数据过滤复用 FormalRecordQueryMapper.formalScope（SQL 层
// 统一施加，报告 Service 仅组合既有聚合 Mapper，不新增 SQL）；期间=from 含、to 不含（[from 日 00:00,
// to 日+1) 归一化，与 DashboardService/AnalysisQueryService 同口径）；百分数 "12.34%"（HALF_UP 2位+%）、
// PP "+5.00个百分点"；零基期 comparisonAvailable=false 不给 rate；软件相关=software_category∈
// {SOFTWARE_DEV,DATA_AI,TEST_OPS}（ringCounts 同口径）。
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.ReportGenerateRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.service.ReportService;
import com.jLu.service.support.ReportExporter;
import com.jLu.support.FixedClock;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class ReportControllerTest {

    // ================= 契约：POST /reports 文件流（Mockito mock Service，不开 Spring 上下文） =================

    @Test
    @DisplayName("[REQ-09][AC-11][plan.md#3.3] format=docx：返回 Word 文档流与正确 Content-Type")
    void generate_docx_shouldReturnWordStream_withContentType() throws Exception {
        ReportService service = Mockito.mock(ReportService.class);
        byte[] payload = "docx-payload".getBytes(StandardCharsets.UTF_8);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("docx")))
                .thenReturn(new ReportExporter.Document(payload, ReportExporter.CONTENT_TYPE_DOCX, "report.docx"));
        ReportController controller = new ReportController(service);

        ResponseEntity<?> response = controller.generate(request("docx", "2026-03-01", "2026-03-31"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("Content-Type"))
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(response.getHeaders().getFirst("Content-Disposition")).contains("report.docx");
        assertThat((byte[]) response.getBody()).isEqualTo(payload);
    }

    @Test
    @DisplayName("[REQ-09][AC-11][plan.md#3.3] format=pdf：返回 PDF 文档流与正确 Content-Type")
    void generate_pdf_shouldReturnPdfStream_withContentType() throws Exception {
        ReportService service = Mockito.mock(ReportService.class);
        byte[] payload = "%PDF-1.4".getBytes(StandardCharsets.ISO_8859_1);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("pdf")))
                .thenReturn(new ReportExporter.Document(payload, ReportExporter.CONTENT_TYPE_PDF, "report.pdf"));
        ReportController controller = new ReportController(service);

        ResponseEntity<?> response = controller.generate(request("pdf", null, null), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("Content-Type")).isEqualTo("application/pdf");
        assertThat(response.getHeaders().getFirst("Content-Disposition")).contains("report.pdf");
        assertThat((byte[]) response.getBody()).isEqualTo(payload);
    }

    @Test
    @DisplayName("[AC-11] 查询收窄条件（时间/企业/区域/岗位/技能）完整透传 Service，报告范围与所选范围一致")
    void generate_shouldPassFilterToService_forNarrowing() throws Exception {
        ReportService service = Mockito.mock(ReportService.class);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("docx")))
                .thenReturn(new ReportExporter.Document(new byte[]{1}, ReportExporter.CONTENT_TYPE_DOCX, "report.docx"));
        ReportController controller = new ReportController(service);
        ReportGenerateRequest request = request("docx", "2026-03-01", "2026-03-31");
        request.getFilter().setEnterpriseNames(Arrays.asList("甲公司"));
        request.getFilter().setCities(Arrays.asList("上海"));
        request.getFilter().setJobNames(Arrays.asList("Java开发"));
        request.getFilter().setStandardTagIds(Arrays.asList("7"));

        controller.generate(request, 1L, "DATA_ANALYST");

        ArgumentCaptor<AnalysisFilter> captor = ArgumentCaptor.forClass(AnalysisFilter.class);
        Mockito.verify(service).generate(captor.capture(), eq("docx"));
        AnalysisFilter filter = captor.getValue();
        assertThat(filter.getFrom()).isEqualTo("2026-03-01");
        assertThat(filter.getTo()).isEqualTo("2026-03-31");
        assertThat(filter.getEnterpriseNames()).containsExactly("甲公司");
        assertThat(filter.getCities()).containsExactly("上海");
        assertThat(filter.getJobNames()).containsExactly("Java开发");
        assertThat(filter.getStandardTagIds()).containsExactly("7");
    }

    // ================= 权限（AC-03/INV-05/INV-15/16，spec.md 用户与角色） =================

    @Test
    @DisplayName("[INV-05] 未登录 401，不触发导出")
    void generate_unauthenticated_shouldReturn401() {
        ReportService service = Mockito.mock(ReportService.class);
        ReportController controller = new ReportController(service);

        ResponseEntity<?> response = controller.generate(request("docx", null, null), null, null);

        assertThat(response.getStatusCodeValue()).isEqualTo(401);
        assertThat(errorOf(response)).isNotEmpty();
        Mockito.verifyNoInteractions(service);
    }

    @Test
    @DisplayName("[AC-03][INV-15/16] 报告编制=数据分析员职责：SYSTEM_ADMIN/教师/审计员/专业负责人越权 403；数据分析员可导出")
    void generate_shouldEnforceRoleGate() throws Exception {
        ReportService service = Mockito.mock(ReportService.class);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("docx")))
                .thenReturn(new ReportExporter.Document(new byte[]{1}, ReportExporter.CONTENT_TYPE_DOCX, "report.docx"));
        ReportController controller = new ReportController(service);

        assertThat(controller.generate(request("docx", null, null), 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request("docx", null, null), 1L, "TEACHER").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request("docx", null, null), 1L, "AUDITOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request("docx", null, null), 1L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.generate(request("docx", null, null), 1L, "DATA_ANALYST").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.generate(request("docx", null, null), 1L, "TEACHER,DATA_ANALYST").getStatusCodeValue()).isEqualTo(200);
    }

    // ================= 失败显式（REQ-09 导出失败不得报告成功 / REQ-30） =================

    @Test
    @DisplayName("[plan.md#3.3] format 缺失或非 docx/pdf：400 显式拒绝")
    void generate_invalidFormat_shouldReturn400() {
        ReportService service = Mockito.mock(ReportService.class);
        ReportController controller = new ReportController(service);

        ResponseEntity<?> missing = controller.generate(request(null, null, null), 1L, "DATA_ANALYST");
        ResponseEntity<?> unsupported = controller.generate(request("xlsx", null, null), 1L, "DATA_ANALYST");

        assertThat(missing.getStatusCodeValue()).isEqualTo(400);
        assertThat(unsupported.getStatusCodeValue()).isEqualTo(400);
        assertThat(errorOf(unsupported)).isNotEmpty();
        Mockito.verifyNoInteractions(service);
    }

    @Test
    @DisplayName("[REQ-09] 业务参数非法（如 standardTagIds 非数字）：400 显式拒绝")
    void generate_serviceIllegalArgument_shouldReturn400() {
        ReportService service = Mockito.mock(ReportService.class);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("docx")))
                .thenThrow(new IllegalArgumentException("standardTagIds 必须为数字 ID：x"));
        ReportController controller = new ReportController(service);
        ReportGenerateRequest request = request("docx", null, null);
        request.getFilter().setStandardTagIds(Arrays.asList("x"));

        ResponseEntity<?> response = controller.generate(request, 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(400);
        assertThat(errorOf(response)).isNotEmpty();
    }

    @Test
    @DisplayName("[REQ-09][REQ-30] 渲染/数据源失败：500 显式报错，不返回文档流、不报告成功")
    void generate_exportFailure_shouldReturn500_notSuccess() {
        ReportService service = Mockito.mock(ReportService.class);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("pdf")))
                .thenThrow(new RuntimeException("PDF 渲染失败：中文字体缺失"));
        ReportController controller = new ReportController(service);

        ResponseEntity<?> response = controller.generate(request("pdf", null, null), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(500);
        assertThat(response.getBody()).isNotInstanceOf(byte[].class);
        assertThat(errorOf(response)).contains("PDF 渲染失败");
    }

    @Test
    @DisplayName("[plan.md#3.6] 下游依赖失败：502 显式报错（不伪装成功产物）")
    void generate_downstreamFailure_shouldReturn502() {
        ReportService service = Mockito.mock(ReportService.class);
        Mockito.when(service.generate(any(AnalysisFilter.class), eq("docx")))
                .thenThrow(new DownstreamServiceException("data-service", "导出数据源不可用"));
        ReportController controller = new ReportController(service);

        ResponseEntity<?> response = controller.generate(request("docx", null, null), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(502);
        assertThat(errorOf(response)).isNotEmpty();
    }

    // ================= 统计口径（真实 ReportService + Mock Mapper，实现与测试一致） =================

    @Test
    @DisplayName("[AC-11][REQ-17] 汇总口径：正式记录/软件三类/企业/城市出数；同比 RATE 与 PP 按 HALF_UP 两位格式化")
    void report_shouldAggregateWithDocumentedStatisticCalibers() throws Exception {
        // 现期：3 条正式记录、软件相关 2 条、企业 2 家、城市 1 个；去年同期：1/1/1
        ReportController controller = controllerWithRealService(3, 1, 2, 1, 2, 1, 1);

        String text = docxText(controller.generate(request("docx", "2026-03-01", "2026-03-31"), 1L, "DATA_ANALYST"));

        // 元信息与建设成效指标卡（内容取自以往全部导入数据汇总、可按条件收窄，AC-11）
        assertThat(text).contains("摘要：本报告取自以往全部导入数据汇总，共 3 条有效正式岗位需求记录（可按查询条件收窄）。");
        assertThat(text).contains("指标值：岗位需求 3 条、企业 2 家、城市 1 个");
        // 课程域指标留空显式标注（用户裁决 2026-12-03，不伪造数值）
        assertThat(countOccurrences(text, "指标值：暂无数据（课程域指标未接入）")).isEqualTo(2);
        // 年度关键结论：同比 RATE = (3-1)/1 = +200.00%（HALF_UP 2位+%）
        assertThat(text).contains("结论标题：岗位需求总量");
        assertThat(text).contains("核心指标值：3 条");
        assertThat(text).contains("趋势标注：同比 200.00%");
        // 软件相关占比 = 2/3 = 66.67%；同比 PP = 66.67%-100.00% = -33.33个百分点
        assertThat(text).contains("结论标题：软件相关岗位占比");
        assertThat(text).contains("核心指标值：66.67%");
        assertThat(text).contains("趋势标注：同比 -33.33个百分点");
        // 企业覆盖：企业精确去重；同比 = (2-1)/1 = +100.00%
        assertThat(text).contains("结论标题：企业覆盖");
        assertThat(text).contains("核心指标值：企业 2 家、城市 1 个");
        assertThat(text).contains("趋势标注：同比 100.00%");
    }

    @Test
    @DisplayName("[AC-22][INV-13] 零基期：趋势标注\"暂无对比\"，不给 rate，不以 0% 冒充")
    void report_zeroBaseline_shouldShowNoComparison_withoutRate() throws Exception {
        ReportController controller = controllerWithRealService(3, 0, 2, 0, 1, 0, 1);

        String text = docxText(controller.generate(request("docx", "2026-03-01", "2026-03-31"), 1L, "DATA_ANALYST"));

        assertThat(text).contains("趋势标注：暂无对比");
        assertThat(text).doesNotContain("同比");
        assertThat(text).doesNotContain("0.00%");
    }

    @Test
    @DisplayName("[REQ-09] 无匹配数据：显式标注\"无匹配数据\"，不伪造结果与数值")
    void report_noData_shouldShowExplicitMarker_notFabricate() throws Exception {
        ReportController controller = controllerWithRealService(0, 0, 0, 0, 0, 0, 0);

        String text = docxText(controller.generate(request("docx", "2026-03-01", "2026-03-31"), 1L, "DATA_ANALYST"));

        assertThat(text).contains("无匹配数据（所选范围内无有效正式数据）");
        assertThat(text).doesNotContain("0 条");
        assertThat(text).doesNotContain("结论标题：");
        assertThat(text).doesNotContain("实践项目成果");
    }

    @Test
    @DisplayName("[AC-11][INV-01] 期间口径：from 含、to 不含（[from 日 00:00, to 日+1)），同比基期=去年同区间")
    void report_shouldNormalizePeriod_andUseLastYearSameWindowAsBaseline() throws Exception {
        FormalRecordQueryMapper formalMapper = Mockito.mock(FormalRecordQueryMapper.class);
        Mockito.when(formalMapper.countFormal(any(AnalysisFilter.class))).thenReturn(3L, 1L);
        DashboardMetricsMapper dashboardMapper = Mockito.mock(DashboardMetricsMapper.class);
        Mockito.when(dashboardMapper.ringCounts(any(AnalysisFilter.class))).thenReturn(ring(2L)).thenReturn(ring(1L));
        Mockito.when(dashboardMapper.countDistinctCompanies(any(AnalysisFilter.class))).thenReturn(2L, 1L);
        Mockito.when(dashboardMapper.countDistinctCities(any(AnalysisFilter.class))).thenReturn(1L);
        ReportController controller = new ReportController(new ReportService(
                formalMapper, dashboardMapper, FixedClock.at(Instant.parse("2026-12-04T02:00:00Z"))));
        ReportGenerateRequest request = request("docx", "2026-03-01", "2026-03-31");
        request.getFilter().setStandardTagIds(Arrays.asList("7"));

        controller.generate(request, 1L, "DATA_ANALYST");

        ArgumentCaptor<AnalysisFilter> captor = ArgumentCaptor.forClass(AnalysisFilter.class);
        Mockito.verify(formalMapper, Mockito.times(2)).countFormal(captor.capture());
        List<AnalysisFilter> calls = captor.getAllValues();
        // 现期：from 含、to 不含（to=2026-03-31 → 上界 2026-04-01 00:00:00，与既有查询服务同口径）
        assertThat(calls.get(0).getFrom()).isEqualTo("2026-03-01 00:00:00");
        assertThat(calls.get(0).getTo()).isEqualTo("2026-04-01 00:00:00");
        assertThat(calls.get(0).getStandardTagIds()).containsExactly("7");
        // 同比基期=去年同区间
        assertThat(calls.get(1).getFrom()).isEqualTo("2025-03-01 00:00:00");
        assertThat(calls.get(1).getTo()).isEqualTo("2025-04-01 00:00:00");
    }

    // ================= 夹具与工具 =================

    private static ReportGenerateRequest request(String format, String from, String to) {
        ReportGenerateRequest request = new ReportGenerateRequest();
        request.setFormat(format);
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(to);
        request.setFilter(filter);
        return request;
    }

    /** 真实 ReportService（Mock 聚合 Mapper + 固定时钟 + 真实渲染/导出），参数=现期/去年各值。 */
    private static ReportController controllerWithRealService(long total, long lastTotal,
                                                              long software, long lastSoftware,
                                                              long companies, long lastCompanies,
                                                              long cities) {
        FormalRecordQueryMapper formalMapper = Mockito.mock(FormalRecordQueryMapper.class);
        Mockito.when(formalMapper.countFormal(any(AnalysisFilter.class))).thenAnswer(inv -> {
            AnalysisFilter f = inv.getArgument(0);
            return isCurrentWindow(f) ? total : lastTotal;
        });
        DashboardMetricsMapper dashboardMapper = Mockito.mock(DashboardMetricsMapper.class);
        Mockito.when(dashboardMapper.ringCounts(any(AnalysisFilter.class))).thenAnswer(inv -> {
            AnalysisFilter f = inv.getArgument(0);
            return ring(isCurrentWindow(f) ? software : lastSoftware);
        });
        Mockito.when(dashboardMapper.countDistinctCompanies(any(AnalysisFilter.class))).thenAnswer(inv -> {
            AnalysisFilter f = inv.getArgument(0);
            return isCurrentWindow(f) ? companies : lastCompanies;
        });
        Mockito.when(dashboardMapper.countDistinctCities(any(AnalysisFilter.class))).thenReturn(cities);
        return new ReportController(new ReportService(
                formalMapper, dashboardMapper, FixedClock.at(Instant.parse("2026-12-04T02:00:00Z"))));
    }

    /** 归一化后现期窗口起点（[from 日 00:00, to 日+1)），其余为去年同区间基期。 */
    private static boolean isCurrentWindow(AnalysisFilter f) {
        return "2026-03-01 00:00:00".equals(f.getFrom());
    }

    private static Map<String, Object> ring(long softwareTotal) {
        Map<String, Object> counts = new HashMap<String, Object>();
        counts.put("software_total", softwareTotal);
        counts.put("collaborative_count", 0L);
        return counts;
    }

    private static String errorOf(ResponseEntity<?> response) {
        Object body = response.getBody();
        assertThat(body).isInstanceOf(Map.class);
        return String.valueOf(((Map<?, ?>) body).get("message")); // T406-⑧ ApiError 契约体
    }

    /** 提取 Word 正文（段落文本以 \n 连接）。 */
    private static String docxText(ResponseEntity<?> response) throws Exception {
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        byte[] docx = (byte[]) response.getBody();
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
