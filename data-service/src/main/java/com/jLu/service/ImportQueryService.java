package com.jLu.service;

// Implements: [REQ-05][AC-07][AC-40][AC-44] tasks.md T069/T070 — plan.md#3.3 导入任务查询与确认数据
// GET /imports（六态筛选分页）、GET /imports/{id}（ImportTaskView+ImportConfirmationData，plan.md#3.5）
// spec.md#REQ-05 人工确认：展示任务编码、文件表头、首行、待确认记录摘要和预匹配结果（AC-07 未匹配字段不静默忽略）
// firstRow=文件首行（2026-12-01 用户裁决 B）：合并文件流式读表头+首行（含未映射列值，零暂存任务同样可展示）；
// mappings[].sourceSample 取同首行对应列值
import com.jLu.config.FileStorage;
import com.jLu.dto.ImportConfirmationData;
import com.jLu.dto.ImportMappingItem;
import com.jLu.dto.ImportTaskView;
import com.jLu.entity.UploadSession;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.support.StreamingFileParser;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ImportQueryService {

    /** plan.md#3.5 ImportTaskStatus 六态词表（统一语言，词表外显式失败） */
    private static final Set<String> IMPORT_STATUSES = new HashSet<>(Arrays.asList(
            "QUEUED", "PENDING", "PROCESSED", "ANALYZING", "COMPLETED", "FAILED"));

    private final ImportTaskMapper importTaskMapper;
    private final ImportFieldMappingMapper mappingMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final UploadMapper uploadMapper;
    private final FileStorage fileStorage;

    public ImportQueryService(ImportTaskMapper importTaskMapper,
                              ImportFieldMappingMapper mappingMapper,
                              RawRecruitmentRecordMapper recordMapper,
                              UploadMapper uploadMapper,
                              FileStorage fileStorage) {
        this.importTaskMapper = importTaskMapper;
        this.mappingMapper = mappingMapper;
        this.recordMapper = recordMapper;
        this.uploadMapper = uploadMapper;
        this.fileStorage = fileStorage;
    }

    // Implements: [AC-07] GET /imports：六态筛选分页（数据范围过滤由服务端执行）
    public Map<String, Object> listTasks(String importStatus, int page, int size) {
        if (importStatus != null && !IMPORT_STATUSES.contains(importStatus)) {
            throw new IllegalArgumentException("导入状态超出六态词表（plan.md#3.5 ImportTaskStatus）：" + importStatus);
        }
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("page/size 必须大于 0：" + page + "/" + size);
        }
        int offset = (page - 1) * size;
        List<Map<String, Object>> rows = importTaskMapper.findPageRows(importStatus, offset, size);
        List<ImportTaskView> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(UploadService.buildTaskView(row));
        }
        Map<String, Object> result = new HashMap<>();
        result.put("items", items);
        result.put("page", page);
        result.put("size", size);
        result.put("total", importTaskMapper.countRows(importStatus));
        return result;
    }

    // Implements: [REQ-05][AC-07][AC-44] GET /imports/{id}：任务视图 + 确认数据
    public ImportTaskView queryTaskDetail(Long taskId) {
        Map<String, Object> taskRow = importTaskMapper.findTaskRowById(taskId);
        if (taskRow == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        ImportTaskView view = UploadService.buildTaskView(taskRow);
        ImportConfirmationData confirmation = new ImportConfirmationData();

        List<Map<String, Object>> mappingRows = mappingMapper.findByTaskId(taskId);
        List<String> sourceHeaders = new ArrayList<>();
        for (Map<String, Object> row : mappingRows) {
            sourceHeaders.add((String) row.get("source_field"));
        }
        confirmation.setSourceHeaders(sourceHeaders);
        confirmation.setRawRecordCount(recordMapper.countByTask(taskId));
        confirmation.setDiagnostic((String) taskRow.get("diagnostic"));

        Map<String, String> firstRow = readFirstRow(taskRow);
        if (firstRow != null) {
            confirmation.setFirstRow(firstRow);
        }

        // 预匹配结果：库内词表→DTO 词表（plan.md#3.4 翻译表，不混用）；未映射行保留（AC-07）
        List<ImportMappingItem> items = new ArrayList<>();
        for (Map<String, Object> row : mappingRows) {
            ImportMappingItem item = new ImportMappingItem();
            item.setSourceHeader((String) row.get("source_field"));
            item.setSystemField((String) row.get("target_field"));
            item.setMatchMethod(toMatchMethod((String) row.get("match_type")));
            item.setStatus(toStatus((String) row.get("status")));
            item.setDiagnostic((String) row.get("diagnostic"));   // 行级诊断显式暴露（如重复映射，2026-12-10 用户裁决）
            if (firstRow != null) {
                item.setSourceSample(firstRow.get(item.getSourceHeader()));
            }
            items.add(item);
        }
        confirmation.setMappings(items);
        view.setConfirmation(confirmation);
        return view;
    }

    /** 文件首行（2026-12-01 用户裁决 B）：流式读表头+首行，取到即停止，不载入全文件 */
    private Map<String, String> readFirstRow(Map<String, Object> taskRow) {
        long sessionId = ((Number) taskRow.get("upload_session_id")).longValue();
        UploadSession session = uploadMapper.findSessionById(sessionId);
        if (session == null) {
            throw new IllegalStateException("上传会话不存在：" + sessionId);
        }
        String fileName = (String) taskRow.get("file_name");
        try (InputStream in = fileStorage.openMerged(session.getSessionCode())) {
            StreamingFileParser.FirstRowResult result =
                    StreamingFileParser.readHeaderAndFirstRow(fileName, in);
            if (result.getFirstRow() == null) {
                return null;   // 仅表头无数据行：firstRow 缺省（plan.md#3.5 firstRow? 可选）
            }
            List<String> header = result.getHeader();
            List<String> row = result.getFirstRow();
            Map<String, String> firstRow = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                firstRow.put(header.get(i), i < row.size() ? row.get(i) : "");
            }
            return firstRow;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("导入文件读取失败 uploadId=" + session.getSessionCode(), e);
        }
    }

    /** 库内词表→DTO 词表（plan.md#3.4 翻译表）：DICT→DICTIONARY、NULL→null */
    private static ImportMappingItem.MatchMethod toMatchMethod(String dbMatchType) {
        if (dbMatchType == null) {
            return null;
        }
        switch (dbMatchType) {
            case "CACHE":
                return ImportMappingItem.MatchMethod.CACHE;
            case "EXACT":
                return ImportMappingItem.MatchMethod.EXACT;
            case "DICT":
                return ImportMappingItem.MatchMethod.DICTIONARY;
            case "AI_SEMANTIC":
                return ImportMappingItem.MatchMethod.AI_SEMANTIC;
            case "MANUAL":
                return ImportMappingItem.MatchMethod.MANUAL;
            default:
                throw new IllegalStateException("库内 match_type 超出词表（plan.md#3.4）：" + dbMatchType);
        }
    }

    /** 库内词表→DTO 词表（plan.md#3.4 翻译表）：PENDING→PENDING_CONFIRMATION */
    private static ImportMappingItem.Status toStatus(String dbStatus) {
        if (dbStatus == null) {
            return null;
        }
        switch (dbStatus) {
            case "PENDING":
                return ImportMappingItem.Status.PENDING_CONFIRMATION;
            case "CONFIRMED":
                return ImportMappingItem.Status.CONFIRMED;
            case "UNMAPPED":
                return ImportMappingItem.Status.UNMAPPED;
            default:
                throw new IllegalStateException("库内 status 超出词表（plan.md#3.4）：" + dbStatus);
        }
    }
}
