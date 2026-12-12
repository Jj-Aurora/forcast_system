package com.jLu.service.support;

// Implements: [REQ-07] 发布时间格式正确性（spec.md#REQ-07「填写时须格式正确」缺陷修复，2026-12-10 用户数据实证）
// POI DataFormatter 对 Excel 内置日期格式 14 渲染为 M/d/yy（如 6/14/24），原解析模式仅接受 4 位年份，
// 导致合法 Excel 日期整行被按「发布时间格式错误」废弃（用户工作簿 16 行全废弃 → 有效记录 0）。
// 非日期文本（如「昨天」）仍须废弃，不得放宽为任意文本。
import com.jLu.dto.ImportMappingItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ImportRecordProjector 建列期发布时间解析测试。
 *
 * @author jLU
 * @date 2026-12-10
 */
class ImportRecordProjectorTest {

    private static ImportMappingItem item(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.EXACT);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);
        return item;
    }

    private static Map<String, Object> buildRowWithPublish(String publishRaw) {
        List<String> header = Arrays.asList("企业名称", "招聘岗位", "发布日期");
        List<ImportMappingItem> items = Arrays.asList(
                item("企业名称", "company_name"),
                item("招聘岗位", "position_name"),
                item("发布日期", "publish_time"));
        ImportRecordProjector.ColumnPlan plan = ImportRecordProjector.ColumnPlan.from(header, items);
        return plan.buildRow(1L, 1, Arrays.asList("京北方", "windows运维工程师", publishRaw), LocalDateTime.now());
    }

    /**
     * Excel 美式短日期（M/d/yy）须按日期解析成功，不得整行废弃。
     *
     */
    @Test
    void buildRow_shouldParseExcelUsShortDateInsteadOfDiscarding() {
        Map<String, Object> row = buildRowWithPublish("6/14/24");

        assertThat(row.get("is_discarded")).as("合法 Excel 日期不得按格式错误废弃").isEqualTo(0);
        assertThat(row.get("publish_time")).isEqualTo(LocalDateTime.of(2024, 6, 14, 0, 0));
    }

    /**
     * Excel 美式短日期（M/d/yyyy）同样可解析。
     *
     */
    @Test
    void buildRow_shouldParseExcelUsShortDateWithFourDigitYear() {
        Map<String, Object> row = buildRowWithPublish("6/14/2024");

        assertThat(row.get("is_discarded")).isEqualTo(0);
        assertThat(row.get("publish_time")).isEqualTo(LocalDateTime.of(2024, 6, 14, 0, 0));
    }

    /**
     * 非日期文本仍按发布时间格式错误废弃（放宽数字日期格式不得放宽为任意文本）。
     *
     */
    @Test
    void buildRow_shouldStillDiscardNonDateText() {
        Map<String, Object> row = buildRowWithPublish("昨天");

        assertThat(row.get("is_discarded")).isEqualTo(1);
        assertThat(row.get("publish_time")).isNull();
    }

    /**
     * 既有格式（yyyy-MM-dd）保持可解析，不回归。
     *
     */
    @Test
    void buildRow_shouldKeepParsingIsoDate() {
        Map<String, Object> row = buildRowWithPublish("2024-06-14");

        assertThat(row.get("is_discarded")).isEqualTo(0);
        assertThat(row.get("publish_time")).isEqualTo(LocalDateTime.of(2024, 6, 14, 0, 0));
    }
}
