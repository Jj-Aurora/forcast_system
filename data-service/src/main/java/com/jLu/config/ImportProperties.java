package com.jLu.config;

// Implements: [REQ-04] tasks.md T010 — plan.md#4.2 导入处理配置（数据服务）
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** 导入处理配置（plan.md#4.2）：默认值见 data-service application.yml。 */
@ConfigurationProperties(prefix = "import")
public class ImportProperties {

    /** 单个导入文件默认上限 3GB（spec.md 非功能需求）。 */
    private DataSize maxFileSize;

    /** 大文件阈值 500MB，超过则走事件模型流式解析（plan.md#4.4）。 */
    private DataSize largeFileThreshold;

    /** 分片大小（会话级记录，plan.md#4.2）。 */
    private DataSize chunkSize;

    /** 解析消费者并发，默认 1（同一时刻仅一个消费者，plan.md#5.3）。 */
    private int parseConsumerConcurrency = 1;

    /** 受保护导入文件存储目录，不暴露为静态 Web 根（plan.md#2.5/4.4）。 */
    private String storageDir;

    public DataSize getMaxFileSize() {
        return maxFileSize;
    }

    public void setMaxFileSize(DataSize maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    public DataSize getLargeFileThreshold() {
        return largeFileThreshold;
    }

    public void setLargeFileThreshold(DataSize largeFileThreshold) {
        this.largeFileThreshold = largeFileThreshold;
    }

    public DataSize getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(DataSize chunkSize) {
        this.chunkSize = chunkSize;
    }

    public int getParseConsumerConcurrency() {
        return parseConsumerConcurrency;
    }

    public void setParseConsumerConcurrency(int parseConsumerConcurrency) {
        this.parseConsumerConcurrency = parseConsumerConcurrency;
    }

    public String getStorageDir() {
        return storageDir;
    }

    public void setStorageDir(String storageDir) {
        this.storageDir = storageDir;
    }
}
