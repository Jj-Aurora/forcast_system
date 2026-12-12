package com.jLu.service;

// Implements: [REQ-04][REQ-07][AC-05][AC-42] plan.md#2.7 后台领取驱动 — 串行解析队列与 AI 批次领取的执行载体
// plan.md#2.7：数据服务按创建顺序从持久化队列单消费者领取执行权（串行解析）、AI 批次领取（条件更新领取，事务外 HTTP）。
// 队列组件只实现"领取+执行一步"，本调度按固定节奏持续领取直到队列排空；
// 领取安全由队列内部 Redis 锁（ADR-05）与条件更新（唯一幂等键）双重保障，多实例安全。
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 导入队列后台调度（plan.md#2.7 后台领取）。
 * <p>
 * 每轮先排空串行解析队列（QUEUED→待处理），再自动启动已处理任务的分析（PROCESSED→分析中，plan.md#2.7 自动启动），
 * 最后排空 AI 打标子任务队列（PENDING→执行）。
 * 单步执行失败已由队列组件落库为 FAILED 并留诊断（失败显式）；
 * 调度层捕获后仅记录日志并结束本轮，下一节奏再试，调度线程不得被异常终止。
 */
@Service
@EnableScheduling
public class ImportQueueScheduler {

    private static final Logger log = LoggerFactory.getLogger(ImportQueueScheduler.class);

    /** 领取节奏：2 秒（联调与运行期对"排队中→待处理"的可见延迟足够短；无任务时仅空轮询）。 */
    private static final long POLL_INTERVAL_MS = 2000L;

    private final ImportParsingQueue parsingQueue;
    private final AiTaggingOrchestrationService taggingOrchestration;

    public ImportQueueScheduler(ImportParsingQueue parsingQueue, AiTaggingOrchestrationService taggingOrchestration) {
        this.parsingQueue = parsingQueue;
        this.taggingOrchestration = taggingOrchestration;
    }

    @Scheduled(fixedDelay = POLL_INTERVAL_MS)
    public void dispatch() {
        drainParsingQueue();
        drainAutoStart();
        drainTaggingQueue();
    }

    /** 串行解析队列：持续领取直到排空（plan.md#2.7 单消费者领取执行权；锁被占用返回 false 视为本轮排空）。 */
    private void drainParsingQueue() {
        while (true) {
            try {
                if (!parsingQueue.processNext()) {
                    return;
                }
            } catch (RuntimeException e) {
                log.error("解析队列领取执行失败（任务诊断已落库），本轮停止领取", e);
                return;
            }
        }
    }

    /** 已处理任务自动启动分析：持续启动直到无已处理任务（plan.md#2.7 自动启动，失败下轮再试）。 */
    private void drainAutoStart() {
        while (true) {
            try {
                if (!taggingOrchestration.startNextAnalysis()) {
                    return;
                }
            } catch (RuntimeException e) {
                log.error("分析自动启动失败，本轮停止启动", e);
                return;
            }
        }
    }

    /** AI 打标子任务队列：持续领取直到排空（plan.md#2.7 AI 批次领取）。 */
    private void drainTaggingQueue() {
        while (true) {
            try {
                if (!taggingOrchestration.processNext()) {
                    return;
                }
            } catch (RuntimeException e) {
                log.error("打标队列领取执行失败，本轮停止领取", e);
                return;
            }
        }
    }
}
