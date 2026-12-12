package com.jLu.service;

// T514 [REQ-32] [AC-53] 模型接入登记（用户裁决 2026-12-12：元数据 CRUD+密钥托管环境变量、
// 「本月调用」=套餐周期已用积分、砍掉出租策略）。
// API Key 不入库不回传（plan.md#4.2：密钥仅 ai-service 环境变量持有）；名称唯一 409；
// 版本防并发覆盖 409（plan.md#3.3）；停用软状态不物理删除（AGENTS.md#禁止物理删除）；审计留痕。
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysModelAccessMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AdminModelAccessService — 模型接入登记管理（台账新增/编辑/启停用）。
 * Implements: [REQ-32][AC-53] — tasks.md T514
 *
 * @author jLU
 * @date 2026-12-12
 */
@Service
public class AdminModelAccessService {

    private final SysModelAccessMapper modelAccessMapper;
    private final AuditRecorder auditRecorder;

    public AdminModelAccessService(SysModelAccessMapper modelAccessMapper, AuditRecorder auditRecorder) {
        this.modelAccessMapper = modelAccessMapper;
        this.auditRecorder = auditRecorder;
    }

    /**
     * 查询模型接入登记台账。
     *
     * @return 台账视图列表（id 为 String 序列化，不含 API Key）
     */
    public List<Map<String, Object>> listModels() {
        List<Map<String, Object>> rows = modelAccessMapper.findAll();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(publicView(row));
        }
        return items;
    }

    /**
     * 新增模型接入登记（AC-53：名称唯一、API Key 不入库）。
     *
     * @param modelName  模型名称（必填唯一）
     * @param provider   服务商（必填）
     * @param accessMode 接入方式（默认 API）
     * @param baseUrl    API Base URL（台账参考）
     * @param remark     备注
     * @param operatorId 操作人 ID
     * @return 新登记视图
     * @throws BusinessValidationException 参数非法
     * @throws StateConflictException      模型名称重复
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createModel(String modelName, String provider, String accessMode,
                                           String baseUrl, String remark, Long operatorId) {
        String name = requireText(modelName, "modelName");
        String providerName = requireText(provider, "provider");
        if (modelAccessMapper.countByModelName(name) > 0) {
            throw new StateConflictException("模型名称已存在：" + name);
        }
        Map<String, Object> params = new HashMap<>();
        params.put("modelName", name);
        params.put("provider", providerName);
        params.put("accessMode", (accessMode == null || accessMode.trim().isEmpty()) ? "API" : accessMode.trim());
        params.put("baseUrl", baseUrl == null || baseUrl.trim().isEmpty() ? null : baseUrl.trim());
        params.put("remark", remark == null || remark.trim().isEmpty() ? null : remark.trim());
        modelAccessMapper.insert(params);
        Object generatedId = params.get("id");
        if (!(generatedId instanceof Number)) {
            throw new IllegalStateException("sys_model_access insert 未回填自增 id：" + name);
        }
        long id = ((Number) generatedId).longValue();
        audit("MODEL_ACCESS_CREATE", id, name, operatorId);
        return detail(id);
    }

    /**
     * 编辑模型接入登记（AC-53：版本防并发覆盖 409）。
     *
     * @param id             登记 ID
     * @param modelName      模型名称
     * @param provider       服务商
     * @param accessMode     接入方式
     * @param baseUrl        API Base URL
     * @param remark         备注
     * @param expectedVersion 期望版本（必填）
     * @param operatorId     操作人 ID
     * @return 更新后视图
     * @throws BusinessValidationException 参数非法
     * @throws ResourceNotFoundException   登记不存在
     * @throws StateConflictException      版本冲突或名称重复
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateModel(Long id, String modelName, String provider, String accessMode,
                                           String baseUrl, String remark, Long expectedVersion, Long operatorId) {
        if (id == null) {
            throw new BusinessValidationException("id 不可为空");
        }
        if (expectedVersion == null) {
            throw new BusinessValidationException("version 不可为空（plan.md#3.3 版本防并发覆盖）");
        }
        String name = requireText(modelName, "modelName");
        String providerName = requireText(provider, "provider");
        Map<String, Object> row = modelAccessMapper.findById(id);
        if (row == null) {
            throw new ResourceNotFoundException("模型接入登记不存在：" + id);
        }
        if (!name.equals(row.get("model_name")) && modelAccessMapper.countByModelNameExcludeId(name, id) > 0) {
            throw new StateConflictException("模型名称已存在：" + name);
        }
        if (modelAccessMapper.updateVersioned(id, name, providerName,
                (accessMode == null || accessMode.trim().isEmpty()) ? "API" : accessMode.trim(),
                baseUrl == null || baseUrl.trim().isEmpty() ? null : baseUrl.trim(),
                remark == null || remark.trim().isEmpty() ? null : remark.trim(),
                expectedVersion) == 0) {
            throw new StateConflictException("模型接入登记并发更新冲突（版本不匹配）：" + id);
        }
        audit("MODEL_ACCESS_UPDATE", id, name, operatorId);
        return detail(id);
    }

    /**
     * 启用/停用模型接入登记（软状态，不物理删除，AC-53）。
     *
     * @param id             登记 ID
     * @param status         1 启用 / 0 停用
     * @param expectedVersion 期望版本（必填）
     * @param operatorId     操作人 ID
     * @return 更新后视图
     * @throws BusinessValidationException 参数非法
     * @throws ResourceNotFoundException   登记不存在
     * @throws StateConflictException      版本冲突
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateStatus(Long id, int status, Long expectedVersion, Long operatorId) {
        if (id == null) {
            throw new BusinessValidationException("id 不可为空");
        }
        if (status != 0 && status != 1) {
            throw new BusinessValidationException("status 必须是 0 或 1");
        }
        if (expectedVersion == null) {
            throw new BusinessValidationException("version 不可为空（plan.md#3.3 版本防并发覆盖）");
        }
        Map<String, Object> row = modelAccessMapper.findById(id);
        if (row == null) {
            throw new ResourceNotFoundException("模型接入登记不存在：" + id);
        }
        if (modelAccessMapper.updateStatusVersioned(id, status, expectedVersion) == 0) {
            throw new StateConflictException("模型接入登记并发更新冲突（版本不匹配）：" + id);
        }
        audit(status == 1 ? "MODEL_ACCESS_ENABLE" : "MODEL_ACCESS_DISABLE", id,
                String.valueOf(row.get("model_name")), operatorId);
        return detail(id);
    }

    /** 必填文本校验（Fail-Fast） */
    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new BusinessValidationException(field + " 不可为空");
        }
        return value.trim();
    }

    /** 读回详情视图 */
    private Map<String, Object> detail(long id) {
        Map<String, Object> row = modelAccessMapper.findById(id);
        if (row == null) {
            throw new IllegalStateException("模型接入登记刚写入即不可读取：" + id);
        }
        return publicView(row);
    }

    /** 写审计（AC-53 登记操作留痕） */
    private void audit(String action, long id, String modelName, Long operatorId) {
        auditRecorder.record(AuditRecord.builder()
                .operationType(action)
                .targetType("MODEL_ACCESS")
                .targetId(String.valueOf(id))
                .actor(String.valueOf(operatorId != null ? operatorId : 0L))
                .scope("GLOBAL")
                .detail("{\"modelName\":\"" + modelName + "\"}")
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());
    }

    /** 视图序列化：id String（plan.md#3.5 DTO id:string），禁止 API Key 字段 */
    private static Map<String, Object> publicView(Map<String, Object> row) {
        Map<String, Object> view = new HashMap<>(row);
        view.put("id", String.valueOf(row.get("id")));
        view.remove("api_key");
        view.remove("apiKey");
        Object updatedAt = row.get("updated_at");
        if (updatedAt instanceof LocalDateTime) {
            view.put("updated_at", DateTimeFormatter.ISO_LOCAL_DATE_TIME.format((LocalDateTime) updatedAt));
        } else if (updatedAt instanceof java.sql.Timestamp) {
            view.put("updated_at",
                    DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(((java.sql.Timestamp) updatedAt).toLocalDateTime()));
        } else if (updatedAt != null) {
            view.put("updated_at", String.valueOf(updatedAt));
        }
        Object createdAt = row.get("created_at");
        if (createdAt instanceof LocalDateTime) {
            view.put("created_at", DateTimeFormatter.ISO_LOCAL_DATE_TIME.format((LocalDateTime) createdAt));
        } else if (createdAt instanceof java.sql.Timestamp) {
            view.put("created_at",
                    DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(((java.sql.Timestamp) createdAt).toLocalDateTime()));
        } else if (createdAt != null) {
            view.put("created_at", String.valueOf(createdAt));
        }
        return view;
    }
}
