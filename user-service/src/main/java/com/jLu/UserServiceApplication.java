package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T008 — user-service 启动入口（plan.md#2.4）
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

// plan.md#1.2：@MapperScan 注册 MyBatis Mapper 接口
@SpringBootApplication
@MapperScan("com.jLu.mapper")
// tasks.md T059/T061：Feign 调用数据/课程服务审计分片与备份提供方（plan.md#3.4）
@EnableFeignClients(basePackages = "com.jLu.client")
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
