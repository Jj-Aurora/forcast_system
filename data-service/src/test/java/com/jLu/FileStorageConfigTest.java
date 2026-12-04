package com.jLu;

// Implements: [REQ-04][AC-47] tasks.md T009 — plan.md#4.2 导入处理（max-file-size=3GB、large-file-threshold=500MB、
// 分片大小、解析消费者并发=1 可配置并生效）、plan.md#2.5 FileStorage（受保护目录校验、不暴露任意路径）、
// plan.md#4.4 导入性能（分片与合并文件流式读写）。
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.config.LocalFileStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class FileStorageConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(ImportPropertiesConfiguration.class);

    @Test
    void importConfiguration_shouldExposeDocumentedDefaults() {
        contextRunner.run(context -> {
            ImportProperties properties = context.getBean(ImportProperties.class);
            assertThat(properties.getMaxFileSize())
                    .as("max-file-size 默认 3GB（spec.md 非功能需求/计划 plan.md#4.2）")
                    .isEqualTo(DataSize.ofGigabytes(3));
            assertThat(properties.getLargeFileThreshold())
                    .as("large-file-threshold 默认 500MB（plan.md#4.2）")
                    .isEqualTo(DataSize.ofMegabytes(500));
            assertThat(properties.getChunkSize())
                    .as("分片大小必须有可配置默认值（plan.md#4.2）")
                    .isNotNull();
            assertThat(properties.getParseConsumerConcurrency())
                    .as("解析消费者并发默认 1（plan.md#4.2/5.3）")
                    .isEqualTo(1);
            assertThat(properties.getStorageDir())
                    .as("受保护存储目录必须可配置（plan.md#2.5）")
                    .isNotBlank();
        });
    }

    @Test
    void importConfiguration_shouldBeOverridable() {
        contextRunner
                .withPropertyValues(
                        "import.max-file-size=1GB",
                        "import.large-file-threshold=10MB",
                        "import.chunk-size=2MB",
                        "import.parse-consumer-concurrency=2",
                        "import.storage-dir=custom-import-storage")
                .run(context -> {
                    ImportProperties properties = context.getBean(ImportProperties.class);
                    assertThat(properties.getMaxFileSize()).isEqualTo(DataSize.ofGigabytes(1));
                    assertThat(properties.getLargeFileThreshold()).isEqualTo(DataSize.ofMegabytes(10));
                    assertThat(properties.getChunkSize()).isEqualTo(DataSize.ofMegabytes(2));
                    assertThat(properties.getParseConsumerConcurrency()).isEqualTo(2);
                    assertThat(properties.getStorageDir()).isEqualTo("custom-import-storage");
                });
    }

    @Test
    void storageDirectory_shouldBeValidatedAtStartup_andCreatedWhenMissing(@TempDir Path tempDir) {
        Path storageDir = tempDir.resolve("import-storage");

        FileStorage storage = new LocalFileStorage(properties(storageDir));

        assertThat(storageDir).as("缺失的受保护目录必须在启动期创建").isDirectory();
        assertThat(storageDir).as("启动期必须完成可写校验（plan.md#2.5）").isWritable();
    }

    @Test
    void storageDirectory_whenPathIsRegularFile_shouldFailExplicitly(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("not-a-dir");
        Files.write(file, "x".getBytes(StandardCharsets.UTF_8));

        Throwable thrown = catchThrowable(() -> new LocalFileStorage(properties(file)));

        assertThat(thrown)
                .as("受保护目录不可用必须显式失败，禁止静默降级（失败显式原则）")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("导入文件存储目录");
    }

    @Test
    void storageDirectory_whenNotCreatable_shouldFailExplicitly(@TempDir Path tempDir) throws IOException {
        Path parentFile = tempDir.resolve("blocked");
        Files.write(parentFile, "x".getBytes(StandardCharsets.UTF_8));
        Path storageDir = parentFile.resolve("import-storage");

        Throwable thrown = catchThrowable(() -> new LocalFileStorage(properties(storageDir)));

        assertThat(thrown)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("导入文件存储目录");
    }

    @Test
    void storageDirectory_whenBlank_shouldFailExplicitly() {
        assertThatThrownBy(() -> new LocalFileStorage(properties(null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("导入文件存储目录");
    }

    @Test
    void uploadDirectory_shouldNotBeExposedAsStaticWebRoot(@TempDir Path tempDir) {
        Map<String, Object> yml = loadModuleYml();
        Object staticLocations = value(yml, "spring", "web", "resources", "static-locations");
        assertThat(staticLocations == null ? "" : String.valueOf(staticLocations))
                .as("上传/导入目录不得暴露为静态 Web 根（plan.md#4.4 安全）")
                .doesNotContain("import-storage");

        contextRunner.withPropertyValues("import.storage-dir=" + tempDir).run(context -> {
            String exposed = context.getEnvironment().getProperty("spring.web.resources.static-locations", "");
            assertThat(exposed)
                    .as("上传/导入目录不得出现在静态资源配置（plan.md#4.4）")
                    .doesNotContain(tempDir.toString());
        });
    }

    @Test
    void fileStorage_shouldStreamChunksAndMergeByteExact(@TempDir Path tempDir) throws IOException {
        FileStorage storage = new LocalFileStorage(properties(tempDir.resolve("import-storage")));
        byte[] chunk0 = "第一段数据-".getBytes(StandardCharsets.UTF_8);
        byte[] chunk1 = "第二段数据".getBytes(StandardCharsets.UTF_8);

        storage.saveChunk("upload-001", 0, new ByteArrayInputStream(chunk0));
        storage.saveChunk("upload-001", 1, new ByteArrayInputStream(chunk1));
        storage.mergeChunks("upload-001", 2);

        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        expected.write(chunk0);
        expected.write(chunk1);
        try (InputStream merged = storage.openMerged("upload-001")) {
            assertThat(readAll(merged))
                    .as("分片与合并文件必须流式读写且字节精确（plan.md#4.4）")
                    .isEqualTo(expected.toByteArray());
        }
        assertThat(storage.mergedSize("upload-001"))
                .isEqualTo(chunk0.length + chunk1.length);
    }

    @Test
    void mergedFile_shouldEnforceConfiguredMaxFileSize(@TempDir Path tempDir) {
        ImportProperties properties = properties(tempDir.resolve("import-storage"));
        properties.setMaxFileSize(DataSize.ofBytes(8));
        FileStorage storage = new LocalFileStorage(properties);

        storage.saveChunk("upload-002", 0, new ByteArrayInputStream(new byte[6]));
        storage.saveChunk("upload-002", 1, new ByteArrayInputStream(new byte[6]));

        assertThatThrownBy(() -> storage.mergeChunks("upload-002", 2))
                .as("max-file-size 必须生效：合并后超限显式拒绝（spec.md 非功能需求）")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("max-file-size");
    }

    @Test
    void uploadId_shouldRejectPathTraversal(@TempDir Path tempDir) {
        FileStorage storage = new LocalFileStorage(properties(tempDir.resolve("import-storage")));

        assertThatThrownBy(() -> storage.saveChunk("../escape", 0, new ByteArrayInputStream(new byte[1])))
                .as("不暴露任意路径（plan.md#2.5）")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.openMerged("..\\escape"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ImportProperties properties(Path storageDir) {
        ImportProperties properties = new ImportProperties();
        properties.setMaxFileSize(DataSize.ofGigabytes(3));
        properties.setLargeFileThreshold(DataSize.ofMegabytes(500));
        properties.setChunkSize(DataSize.ofMegabytes(10));
        properties.setParseConsumerConcurrency(1);
        properties.setStorageDir(storageDir == null ? "" : storageDir.toString());
        return properties;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static Map<String, Object> loadModuleYml() {
        try (InputStream in = FileStorageConfigTest.class.getClassLoader().getResourceAsStream("application.yml")) {
            assertThat(in).as("data-service application.yml 必须存在（tasks.md T010）").isNotNull();
            return new org.yaml.snakeyaml.Yaml().load(in);
        } catch (IOException e) {
            throw new IllegalStateException("读取 application.yml 失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Object value(Map<String, Object> config, String... path) {
        Object current = config;
        for (String segment : path) {
            if (!(current instanceof Map)) {
                return null;
            }
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }

    @Configuration
    @EnableConfigurationProperties(ImportProperties.class)
    static class ImportPropertiesConfiguration {
    }
}
