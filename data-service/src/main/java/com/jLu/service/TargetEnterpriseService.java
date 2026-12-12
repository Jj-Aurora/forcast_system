package com.jLu.service;

// Implements: [REQ-10][AC-15][INV-04][INV-07][INV-09] tasks.md T124 — 目标企业清单维护服务
// spec.md#REQ-10/术语表"目标企业清单"（数据分析员手工增删或 Excel 批量导入维护，保存后生效并保留
//   审计记录；清单内企业软数智云归属由 AI 自动判定，自动生效、不可人工修正）；
// spec.md#AC-15（保存生效并留审计）、INV-04（归属无任何人工修正入口）、
//   INV-07（AI 失败显式暴露诊断、已保存成果保留并允许重试）、INV-09（AI 判定异步执行）。
// plan.md#2.7：目标企业清单保存单事务应用增删并写本地审计（service/support/AuditRecorder 同事务）；
//   软数智云归属由 AI 异步判定后单独更新，判定前为未判定（NULL，不以 0 冒充）。
// 异步判定载体（自裁，与 AiTaggingOrchestrationService.processNext 同构）：judgePendingSoftDataIntelCloud()
//   为后台拉取式工作方法——持久化"未判定"状态（is_soft_data_intel_cloud IS NULL）由后台执行器拉起，
//   HTTP 调用在数据库事务外、逐条条件回填；失败→保持未判定+显式诊断，重试=再次执行（只补未判定项），
//   不影响清单保存与审计（plan.md#1.5）。
// 基础清洗（spec.md 术语表）：企业名称以 BasicNameCleaner 清洗后保存（与 raw_recruitment_record
//   .cleaned_company_name 同口径，精确匹配参与覆盖率）；不合并同义名称。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.TargetEnterpriseImportResult;
import com.jLu.dto.TargetEnterpriseSaveRequest;
import com.jLu.dto.TargetEnterpriseView;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.BasicNameCleaner;
import com.jLu.service.support.QueryResultCache;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 目标企业清单维护用例服务（业务规则集中在此，Mapper 只持久化，plan.md#2.2）。 */
@Service
public class TargetEnterpriseService {

    /** 时间戳序列化（contracts 口径：ISO 8601，yyyy-MM-dd'T'HH:mm:ss）。 */
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 审计动作词表（data_audit_record.action，与既有"标准标签新增/修改/合并"同口径）。 */
    static final String AUDIT_CREATE = "目标企业新增";
    static final String AUDIT_DELETE = "目标企业删除";
    static final String AUDIT_IMPORT = "目标企业导入";

    /** 审计对象类型（ENTITY-18 既有词表：TARGET_ENTERPRISE）。 */
    static final String TARGET_TYPE_TARGET_ENTERPRISE = "TARGET_ENTERPRISE";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(TargetEnterpriseService.class);

    private final TargetEnterpriseMapper targetEnterpriseMapper;
    private final AuditRecorder auditRecorder;
    private final AiCapabilityClient aiCapabilityClient;
    private final Clock clock;
    private final QueryResultCache queryResultCache;

    public TargetEnterpriseService(TargetEnterpriseMapper targetEnterpriseMapper,
                                   DataAuditRecordMapper dataAuditRecordMapper,
                                   AiCapabilityClient aiCapabilityClient,
                                   Clock clock,
                                   QueryResultCache queryResultCache) {
        this.targetEnterpriseMapper = targetEnterpriseMapper;
        this.auditRecorder = new AuditRecorder(dataAuditRecordMapper);
        this.aiCapabilityClient = aiCapabilityClient;
        this.clock = clock;
        this.queryResultCache = queryResultCache;
    }

    /** 清单查询（keyword=企业名模糊，可空）。 */
    public List<TargetEnterpriseView> listTargets(String keyword) {
        List<TargetEnterpriseView> views = new ArrayList<TargetEnterpriseView>();
        for (Map<String, Object> row : targetEnterpriseMapper.findTargets(trimOrNull(keyword))) {
            views.add(viewOf(row));
        }
        return views;
    }

    /**
     * 手工新增目标企业（plan.md#3.3 POST /enterprises/targets）：单事务保存 + 写审计（AC-15）。
     * 软数智云归属固定未判定（NULL），由 AI 异步判定后单独更新（INV-04/09，无任何人工修正入口）。
     *
     * @throws IllegalArgumentException    参数缺失（400）
     * @throws BusinessValidationException 企业名称为空（422）
     * @throws StateConflictException      清单已存在同名企业（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public TargetEnterpriseView createTarget(TargetEnterpriseSaveRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("企业项不可为 null");
        }
        String enterpriseName = requireCleanedName(request.getEnterpriseName());
        if (targetEnterpriseMapper.findIdByName(enterpriseName) != null) {
            throw new StateConflictException("目标企业清单中已存在同名企业：" + enterpriseName);
        }
        targetEnterpriseMapper.insertTarget(enterpriseName, "MANUAL", userId);
        Long id = requireIdByName(enterpriseName);
        auditRecorder.record(userId, null, AUDIT_CREATE, TARGET_TYPE_TARGET_ENTERPRISE, id,
                auditDetail(enterpriseName, "MANUAL"), LocalDateTime.now(clock));
        // 失效时机③（spec.md#术语表-查询结果缓存）：目标企业清单保存 → 立即失效看板/查询结果缓存
        invalidateQueryResultCache("目标企业清单保存（新增 id=" + id + "）");
        return viewOf(targetEnterpriseMapper.findById(id));
    }

    /**
     * 带版本删除目标企业（plan.md#3.3 DELETE /enterprises/targets/{id}）：单事务删除 + 写审计（AC-15）。
     *
     * @throws IllegalArgumentException    版本缺失/非数字（400）
     * @throws ResourceNotFoundException   目标企业不存在（404）
     * @throws StateConflictException      版本不匹配或并发冲突（409）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteTarget(Long id, String version, Long userId) {
        if (id == null) {
            throw new IllegalArgumentException("id 不可为 null");
        }
        if (version == null || version.trim().isEmpty()) {
            throw new IllegalArgumentException("版本必填（plan.md#3.3 删除目标企业：版本）");
        }
        int expectedVersion;
        try {
            expectedVersion = Integer.parseInt(version.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("版本必须为数字：" + version);
        }
        Map<String, Object> row = targetEnterpriseMapper.findById(id);
        if (row == null) {
            throw new ResourceNotFoundException("目标企业不存在：" + id);
        }
        if (((Number) row.get("version")).intValue() != expectedVersion) {
            throw new StateConflictException("版本不匹配，禁止按过期版本删除：" + id);
        }
        if (targetEnterpriseMapper.deleteByIdAndVersion(id, expectedVersion) == 0) {
            throw new StateConflictException("并发修改冲突，请重新加载后重试：" + id);
        }
        auditRecorder.record(userId, null, AUDIT_DELETE, TARGET_TYPE_TARGET_ENTERPRISE, id,
                auditDetail((String) row.get("enterprise_name"), null), LocalDateTime.now(clock));
        // 失效时机③（spec.md#术语表-查询结果缓存）：目标企业清单保存（删除生效）→ 立即失效看板/查询结果缓存
        invalidateQueryResultCache("目标企业清单保存（删除 id=" + id + "）");
    }

    /**
     * Excel 批量导入目标企业（plan.md#3.3 POST /enterprises/targets/imports）：
     * 单事务应用全部成功行 + 写一条导入审计（AC-15）；失败明细逐行给出原因（外部约束 7），
     * 单行失败不静默跳过、不中断其余行。
     *
     * @param content Excel 内容流（首行为表头，后续行首列=企业名称）
     * @throws IllegalArgumentException    文件缺失、无数据行（400）
     * @throws BusinessValidationException Excel 解析失败（422，显式诊断）
     */
    @Transactional(rollbackFor = Exception.class)
    public TargetEnterpriseImportResult importTargets(String fileName, InputStream content, Long userId) {
        if (content == null) {
            throw new IllegalArgumentException("导入文件必填（plan.md#3.3 multipart file）");
        }
        List<RowValue> rows = parseRows(content);
        if (rows.isEmpty()) {
            throw new BusinessValidationException("Excel 中未解析到任何数据行（首行为表头）").addDetail("fileName", fileName);
        }
        TargetEnterpriseImportResult result = new TargetEnterpriseImportResult();
        result.setTotal(rows.size());
        Map<String, Integer> seenInFile = new LinkedHashMap<String, Integer>();
        for (RowValue rowValue : rows) {
            String cleaned = BasicNameCleaner.clean(rowValue.value);
            if (cleaned == null || cleaned.isEmpty()) {
                result.getFailures().add(new TargetEnterpriseImportResult.Failure(
                        rowValue.row, rowValue.value == null ? "" : rowValue.value.trim(), "企业名称为空"));
                continue;
            }
            if (seenInFile.containsKey(cleaned)) {
                result.getFailures().add(new TargetEnterpriseImportResult.Failure(
                        rowValue.row, cleaned, "文件内重复（第 " + seenInFile.get(cleaned) + " 行已出现）"));
                continue;
            }
            seenInFile.put(cleaned, rowValue.row);
            if (targetEnterpriseMapper.findIdByName(cleaned) != null) {
                result.getFailures().add(new TargetEnterpriseImportResult.Failure(
                        rowValue.row, cleaned, "目标企业清单中已存在同名企业"));
                continue;
            }
            targetEnterpriseMapper.insertTarget(cleaned, "IMPORT", userId);
            result.getSuccesses().add(viewOf(targetEnterpriseMapper.findById(requireIdByName(cleaned))));
        }
        result.setSuccessCount(result.getSuccesses().size());
        result.setFailureCount(result.getFailures().size());
        Map<String, Object> detail = new LinkedHashMap<String, Object>();
        detail.put("fileName", fileName);
        detail.put("successCount", result.getSuccessCount());
        detail.put("failureCount", result.getFailureCount());
        auditRecorder.record(userId, null, AUDIT_IMPORT, TARGET_TYPE_TARGET_ENTERPRISE, null,
                toJson(detail), LocalDateTime.now(clock));
        // 失效时机③（spec.md#术语表-查询结果缓存）：目标企业清单保存（批量导入）→ 立即失效看板/查询结果缓存
        invalidateQueryResultCache("目标企业清单保存（批量导入 fileName=" + fileName + "）");
        return result;
    }

    /** 失效看板/查询结果缓存（键前缀 dash:）；失败显式记录，不放大为业务故障（plan.md#1.5）。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            queryResultCache.invalidateAll();
        } catch (RuntimeException e) {
            log.error("看板/查询结果缓存失效失败（{}），下次查询回源：原因：{}", reason, e.getMessage(), e);
        }
    }

    /**
     * 软数智云归属 AI 异步判定（INV-04/09、plan.md#2.7 归属单独更新）：
     * 对全部未判定（NULL）企业调用 AI 企业标记能力，成功自动生效（1=是/0=否，不以 0 冒充未判定）。
     * HTTP 调用在数据库事务外；失败→归属保持未判定、显式暴露诊断（服务、请求 ID、摘要），
     * 已判定成功项保留，允许重试（再次执行仅补未判定项，INV-07）。
     *
     * @return 本次判定成功回填的企业数
     * @throws DownstreamServiceException AI 调用失败或响应非法（显式诊断，不吞错）
     */
    public int judgePendingSoftDataIntelCloud() {
        List<Map<String, Object>> pending = targetEnterpriseMapper.findPendingSoftJudgment();
        if (pending.isEmpty()) {
            return 0;
        }
        List<CompanyInput> companies = new ArrayList<CompanyInput>();
        for (Map<String, Object> row : pending) {
            companies.add(new CompanyInput(
                    String.valueOf(((Number) row.get("id")).longValue()),
                    (String) row.get("enterprise_name")));
        }
        List<MarkedCompany> marked;
        try {
            marked = aiCapabilityClient.markEnterprises(new EnterpriseMarkingRequest(companies));
        } catch (RuntimeException e) {
            throw new DownstreamServiceException("ai-service", judgmentFailureSummary(e));
        }
        if (marked == null) {
            throw new DownstreamServiceException("ai-service",
                    "目标企业软数智云归属 AI 判定响应为 null：service=ai-service，摘要=响应体缺失");
        }
        int judged = 0;
        for (MarkedCompany company : marked) {
            Integer flag = company.getAiFlag();
            if (company.getId() == null || flag == null || (flag.intValue() != 0 && flag.intValue() != 1)) {
                throw new DownstreamServiceException("ai-service",
                        "目标企业软数智云归属 AI 判定响应非法（aiFlag 必须数字 0/1，plan.md#3.4）："
                                + "service=ai-service，摘要=id=" + company.getId() + "，aiFlag=" + flag);
            }
            judged += targetEnterpriseMapper.updateSoftDataIntelCloud(
                    Long.parseLong(company.getId()), flag.intValue());
        }
        return judged;
    }

    // ---------- 校验与派生 ----------

    /** 基础清洗（spec.md 术语表）+ 必填校验：空名称 422 显式拒绝，不静默落库。 */
    private static String requireCleanedName(String rawName) {
        String cleaned = BasicNameCleaner.clean(rawName);
        if (cleaned == null || cleaned.isEmpty()) {
            throw new BusinessValidationException("企业名称必填").addDetail("enterpriseName", "企业名称不可为空");
        }
        return cleaned;
    }

    private Long requireIdByName(String enterpriseName) {
        Long id = targetEnterpriseMapper.findIdByName(enterpriseName);
        if (id == null) {
            throw new IllegalStateException("目标企业写入后不可读，数据一致性风险：" + enterpriseName);
        }
        return id;
    }

    /** AI 判定失败摘要（plan.md#1.6）：保留服务、请求 ID、超时/响应摘要；显式失败不掩盖。 */
    private static String judgmentFailureSummary(RuntimeException e) {
        if (e instanceof DownstreamServiceException) {
            return e.getMessage();   // 客户端已保留服务/请求 ID/摘要
        }
        String requestId = MDC.get(com.jLu.config.LoggingConfig.REQUEST_ID_MDC_KEY);
        return "目标企业软数智云归属 AI 判定失败：service=ai-service，requestId="
                + (requestId == null ? "无" : requestId) + "，摘要=" + e.getMessage();
    }

    /** 解析 Excel 数据行（首行为表头跳过；首列=企业名称）；解析失败显式 422，不产生空导入。 */
    private static List<RowValue> parseRows(InputStream content) {
        List<RowValue> rows = new ArrayList<RowValue>();
        try (Workbook workbook = WorkbookFactory.create(content)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new BusinessValidationException("Excel 解析失败：文件内没有工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                Cell cell = row == null ? null : row.getCell(0);
                rows.add(new RowValue(i + 1, cell == null ? null : cell.toString()));
            }
        } catch (BusinessValidationException e) {
            throw e;
        } catch (IOException e) {
            throw new BusinessValidationException("Excel 解析失败：" + e.getMessage());
        } catch (RuntimeException e) {
            throw new BusinessValidationException("Excel 解析失败：" + e.getMessage());
        }
        return rows;
    }

    private static TargetEnterpriseView viewOf(Map<String, Object> row) {
        TargetEnterpriseView view = new TargetEnterpriseView();
        view.setId(String.valueOf(((Number) row.get("id")).longValue()));
        view.setEnterpriseName((String) row.get("enterpriseName"));
        view.setSource((String) row.get("source"));
        view.setStatus((String) row.get("status"));
        view.setCreatedBy(row.get("createdBy") == null
                ? null : String.valueOf(((Number) row.get("createdBy")).longValue()));
        view.setSoftDataIntelCloud(toInteger(row.get("isSoftDataIntelCloud")));
        view.setVersion(String.valueOf(((Number) row.get("version")).intValue()));
        view.setCreatedAt(formatTime(row.get("createdAt")));
        view.setUpdatedAt(formatTime(row.get("updatedAt")));
        return view;
    }

    /** tinyint(1) JDBC 驱动可能映射为 Boolean，统一转 Integer（1/0/null）。 */
    private static Integer toInteger(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean) {
            return ((Boolean) value) ? 1 : 0;
        }
        return ((Number) value).intValue();
    }

    private static String formatTime(Object value) {
        if (value instanceof LocalDateTime) {
            return DATE_TIME.format((LocalDateTime) value);
        }
        if (value instanceof java.sql.Timestamp) {
            return DATE_TIME.format(((java.sql.Timestamp) value).toLocalDateTime());
        }
        return null;
    }

    private static String auditDetail(String enterpriseName, String source) {
        Map<String, Object> detail = new LinkedHashMap<String, Object>();
        detail.put("enterpriseName", enterpriseName);
        if (source != null) {
            detail.put("source", source);
        }
        return toJson(detail);
    }

    private static String toJson(Map<String, Object> detail) {
        try {
            return OBJECT_MAPPER.writeValueAsString(detail);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审计明细序列化失败", e);
        }
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    /** Excel 数据行（行号=Excel 展示行号，从 1 计；首行为表头）。 */
    private static final class RowValue {
        private final int row;
        private final String value;

        private RowValue(int row, String value) {
            this.row = row;
            this.value = value;
        }
    }
}
