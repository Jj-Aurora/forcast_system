package com.jLu.controller;

// Implements: [REQ-09][REQ-10][REQ-11][REQ-12][REQ-13][REQ-14][REQ-15][ARCH-ADR-05] tasks.md T147 —
// 看板/查询结果缓存内部失效端点测试（红→绿 TDD）
// plan.md#3.4 内部 API 表：数据服务 POST /internal/cache/invalidate（调用方=课程服务，课程内容/建议生效时）
//   失效看板/查询结果缓存（键前缀 dash:）；调用失败记录日志并下次查询回源，不阻断课程生效。
// plan.md#3.2/3.4：/internal/** 仅内部路由，网关不对外路由；不提供任何对外缓存管理接口
//   （内存项目裁决：失效仅四类业务触发点 + 内部端点，无对外缓存管理 API）。
// 失败显式（plan.md#1.5）：Redis 不可用时失效失败显式 503，不得静默返回成功。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryView;
import com.fasterxml.jackson.core.type.TypeReference;
import com.jLu.service.support.QueryResultCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

import redis.clients.jedis.Jedis;

/**
 * InternalCacheController 测试（T147）。
 *
 * 契约：
 *   1. POST /internal/cache/invalidate 全量失效 dash: 前缀键族（按查询参数维度的键族整体失效），
 *      失效后查询回源重算（失效时机④：课程内容/建议生效，课程服务调用本端点）；
 *   2. 仅内部路由：仅暴露 POST /internal/cache/invalidate，无任何对外缓存管理 API；
 *   3. 失效失败显式 503，不静默成功（调用方记录日志、下次查询回源，不阻断课程生效）。
 */
class InternalCacheControllerTest {

    private static final TypeReference<AnalysisQueryView> VIEW_TYPE = new TypeReference<AnalysisQueryView>() {};

    private RedisServer redisServer;
    private JedisConnectionFactory connectionFactory;
    private StringRedisTemplate template;
    private QueryResultCache cache;
    private InternalCacheController controller;

    @BeforeEach
    void setup() throws IOException, InterruptedException {
        int port = freePort();
        redisServer = RedisServer.newRedisServer(port);
        redisServer.start();

        boolean ready = false;
        for (int i = 0; i < 40; i++) {
            try (Jedis jedis = new Jedis("127.0.0.1", port)) {
                if ("PONG".equals(jedis.ping())) { ready = true; break; }
            } catch (Exception ignored) {}
            Thread.sleep(50);
        }
        if (!ready) throw new AssertionError("redis not ready");

        connectionFactory = new JedisConnectionFactory(
            new RedisStandaloneConfiguration("127.0.0.1", port));
        connectionFactory.afterPropertiesSet();
        template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();
        cache = new QueryResultCache(template, Duration.ofMinutes(10));
        controller = new InternalCacheController(cache);
    }

    @AfterEach
    void teardown() throws IOException {
        if (connectionFactory != null) connectionFactory.destroy();
        if (redisServer != null) {
            try { redisServer.stop(); } catch (NullPointerException ignored) {}
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    private static AnalysisFilter filterOf(String city) {
        AnalysisFilter filter = new AnalysisFilter();
        List<String> cities = new ArrayList<String>();
        cities.add(city);
        filter.setCities(cities);
        return filter;
    }

    private static AnalysisQueryView view(String key) {
        AnalysisQueryView view = new AnalysisQueryView();
        view.setDimension("city");
        AnalysisQueryView.Item item = new AnalysisQueryView.Item();
        item.setKey(key);
        item.setCount(1);
        view.getItems().add(item);
        view.setTotalCount(1);
        return view;
    }

    @Test
    @DisplayName("[REQ-09~15] 课程内容/建议生效调用本端点 → dash: 键族整体失效、下次查询回源重算（失效时机④），其他键前缀不受影响")
    void invalidate_shouldWipeDashKeyFamily_andNextQueryRecomputes() {
        AtomicInteger computes = new AtomicInteger();
        cache.getOrCompute("analysis", filterOf("南京"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("南京");
        });
        cache.getOrCompute("dashboard/metrics", filterOf("苏州"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("苏州");
        });
        template.opsForValue().set("data:mapping:fp", "keep");
        assertThat(template.keys("dash:*")).hasSize(2);

        ResponseEntity<?> response = controller.invalidate();

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertThat(body.get("service")).isEqualTo("data-service");
        assertThat(String.valueOf(body.get("status"))).isEqualTo("ok");
        assertThat(template.keys("dash:*")).as("dash: 键族必须整体失效").isEmpty();
        assertThat(template.opsForValue().get("data:mapping:fp"))
                .as("其他服务键前缀不受影响（plan.md#4.2 键前缀按服务隔离）").isEqualTo("keep");

        AnalysisQueryView recomputed = cache.getOrCompute("analysis", filterOf("南京"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("南京");
        });
        assertThat(computes.get())
                .as("失效后必须回源重算，不返回失效前缓存（spec.md#术语表-查询结果缓存）")
                .isEqualTo(3);
        assertThat(recomputed.getItems().get(0).getKey()).isEqualTo("南京");
    }

    @Test
    @DisplayName("[ARCH-ADR-05] 仅内部路由：仅暴露 POST /internal/cache/invalidate（plan.md#3.2/3.4 网关不对外路由），无对外缓存管理 API")
    void invalidate_shouldBeExposedOnlyAsInternalPostRoute() {
        RequestMapping classMapping = InternalCacheController.class.getAnnotation(RequestMapping.class);
        assertThat(classMapping).as("内部端点必须声明在 /internal/** 命名空间").isNotNull();
        assertThat(classMapping.value()).containsExactly("/internal/cache");

        int handlerMethods = 0;
        for (Method method : InternalCacheController.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(PostMapping.class)) {
                handlerMethods++;
                for (String path : method.getAnnotation(PostMapping.class).value()) {
                    assertThat(path).isEqualTo("/invalidate");
                }
            }
            assertThat(method.isAnnotationPresent(GetMapping.class)
                            || method.isAnnotationPresent(PutMapping.class)
                            || method.isAnnotationPresent(DeleteMapping.class)
                            || method.isAnnotationPresent(PatchMapping.class))
                    .as("不得提供 GET/PUT/DELETE/PATCH 等对外缓存管理操作（内存项目裁决）")
                    .isFalse();
        }
        assertThat(handlerMethods).as("仅一个内部失效端点 POST /internal/cache/invalidate").isEqualTo(1);
    }

    @Test
    @DisplayName("[ARCH-ADR-05] Redis 不可用 → 失效失败显式 503（失败显式，不静默成功；调用方记日志不阻断课程生效）")
    void invalidate_shouldFailExplicitly_whenRedisUnavailable() {
        @SuppressWarnings("unchecked")
        StringRedisTemplate broken = Mockito.mock(StringRedisTemplate.class);
        Mockito.when(broken.keys(Mockito.anyString()))
                .thenThrow(new RuntimeException("Redis 连接失败（模拟）"));
        InternalCacheController failing = new InternalCacheController(
                new QueryResultCache(broken, Duration.ofMinutes(10)));

        ResponseEntity<?> response = failing.invalidate();

        assertThat(response.getStatusCodeValue())
                .as("缓存失效失败必须显式暴露，不得静默返回成功（plan.md#1.5）")
                .isEqualTo(503);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertThat(String.valueOf(body.get("message"))).contains("查询结果缓存失效失败");
    }
}
