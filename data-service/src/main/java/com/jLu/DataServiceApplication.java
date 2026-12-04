package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T008 — data-service 启动入口（plan.md#2.4）
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;

// plan.md#1.2：@MapperScan 注册 MyBatis Mapper 接口
// @EnableFeignClients：AiCapabilityClient（plan.md#1.7 ADR-04，tasks.md T090）
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.jLu.mapper")
@EnableFeignClients("com.jLu.client")
public class DataServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(DataServiceApplication.class, args);
    }
}
