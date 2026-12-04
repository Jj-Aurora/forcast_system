package com.jLu.service;

// Implements: [REQ-28][AC-09][AC-36][AC-45][INV-10][INV-17] tasks.md T095/T096 — 自动正式发布服务
// plan.md#2.7"全部成功后的自动正式发布"+ plan.md#5.3 发布表逐行：
//   非终态 → 不发布保持分析中、正式数据不变；任一失败 → 转失败（保留诊断），不发布；
//   全部成功 → 本地事务内复核后原子更新正式数据并转已完成（不跨库 Join，plan.md#1.4）；
//   并发完成回调最多发布一次（selectForUpdate 锁 + 条件状态迁移，INV-17）；重复回调幂等返回既有结果（AC-45）。
// spec.md#INV-10（全部异步打标与分析成功后才自动正式导入，任一环节失败或未结束均不得发布）
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.service.support.QueryResultCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class AutoPublishService {

    private static final Logger log = LoggerFactory.getLogger(AutoPublishService.class);

    private final ImportTaskMapper importTaskMapper;
    private final AiTaggingTaskMapper taggingTaskMapper;
    private final RawRecruitmentRecordMapper recordMapper;
    private final Clock clock;
    private final QueryResultCache queryResultCache;

    public AutoPublishService(ImportTaskMapper importTaskMapper,
                              AiTaggingTaskMapper taggingTaskMapper,
                              RawRecruitmentRecordMapper recordMapper,
                              Clock clock,
                              QueryResultCache queryResultCache) {
        this.importTaskMapper = importTaskMapper;
        this.taggingTaskMapper = taggingTaskMapper;
        this.recordMapper = recordMapper;
        this.clock = clock;
        this.queryResultCache = queryResultCache;
    }

    /**
     * 自动完成检查与发布（plan.md#5.3 发布表）：单事务锁定任务后复核全部子任务状态。
     * 返回 {taskStatus, published}：published=本次是否执行发布动作；已完成任务幂等返回既有结果（AC-45）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> tryPublish(Long taskId) {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId 不可为 null");
        }
        Map<String, Object> locked = importTaskMapper.selectForUpdate(taskId);
        if (locked == null) {
            throw new ResourceNotFoundException("导入任务不存在：" + taskId);
        }
        String status = (String) locked.get("status");
        if ("COMPLETED".equals(status)) {
            return result("COMPLETED", false);   // 重复回调幂等返回既有结果，不重复发布
        }
        if (!"ANALYZING".equals(status)) {
            throw new StateConflictException(
                    "仅分析中/已完成任务执行自动发布检查（当前状态：" + status + "）");
        }
        List<Map<String, Object>> subTasks = taggingTaskMapper.findByTaskId(taskId);
        if (subTasks.isEmpty()) {
            throw new IllegalStateException("打标子任务缺失（uk_tagging_task_type 不一致，INV-17）：" + taskId);
        }
        boolean anyFailed = false;
        boolean anyNonTerminal = false;
        List<String> failures = new ArrayList<String>();
        for (Map<String, Object> subTask : subTasks) {
            String subStatus = (String) subTask.get("status");
            if ("FAILED".equals(subStatus)) {
                anyFailed = true;
                failures.add(subTask.get("tag_type") + "：" + subTask.get("diagnostic"));
            } else if (!"SUCCESS".equals(subStatus)) {
                anyNonTerminal = true;
            }
        }
        if (anyFailed) {
            // 任一失败 → 转失败保留诊断（INV-07），正式数据不变（AC-36）
            importTaskMapper.transitionAnalyzingToFailed(taskId,
                    "AI 打标失败（" + join(failures) + "）");
            return result("FAILED", false);
        }
        if (anyNonTerminal) {
            return result("ANALYZING", false);   // 未结束不发布，保持分析中（INV-10）
        }
        // 全部成功：条件迁移+正式数据更新在同一本地事务内（并发最多发布一次，INV-17）
        if (importTaskMapper.transitionAnalyzingToCompleted(taskId, LocalDateTime.now(clock)) != 1) {
            throw new IllegalStateException("分析中→已完成条件迁移失败（并发发布竞争，INV-17）：" + taskId);
        }
        recordMapper.markValidRecordsFormal(taskId);
        // 失效时机①（spec.md#术语表-查询结果缓存）：正式导入完成 → 立即失效看板/查询结果缓存；
        // 缓存故障只显式记录不阻断发布（plan.md#1.5），下次查询回源
        invalidateQueryResultCache("正式导入完成（taskId=" + taskId + "）");
        return result("COMPLETED", true);
    }

    /** 失效看板/查询结果缓存（键前缀 dash:）；失败显式记录，不放大为发布故障。 */
    private void invalidateQueryResultCache(String reason) {
        try {
            queryResultCache.invalidateAll();
        } catch (RuntimeException e) {
            log.error("看板/查询结果缓存失效失败（{}），下次查询回源：原因：{}", reason, e.getMessage(), e);
        }
    }

    private static Map<String, Object> result(String taskStatus, boolean published) {
        Map<String, Object> result = new HashMap<String, Object>();
        result.put("taskStatus", taskStatus);
        result.put("published", published);
        return result;
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append("；");
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
