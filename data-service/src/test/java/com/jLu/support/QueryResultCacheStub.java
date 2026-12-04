package com.jLu.support;

// Implements: [ARCH-ADR-05] tasks.md T147 — 查询结果缓存测试替身：永远未命中的空缓存。
// 既有用例不关心缓存行为（命中/失效语义由 QueryResultCacheTest、InternalCacheControllerTest 覆盖），
// 传入空缓存替身保证其断言与无缓存时完全一致（spec.md#非功能需求-缓存：缓存不得改变业务口径）。
import com.jLu.config.RedisTtlProperties;
import com.jLu.service.support.QueryResultCache;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 查询结果缓存测试替身：读永远未命中、写不落地（行为等同无缓存）。 */
public final class QueryResultCacheStub {

    private QueryResultCacheStub() {
    }

    /** 空查询结果缓存（每次查询都回源，不缓存不失效）。 */
    public static QueryResultCache empty() {
        return new QueryResultCache(
                Mockito.mock(StringRedisTemplate.class, Mockito.RETURNS_DEEP_STUBS),
                RedisTtlProperties.DEFAULT_CACHE_TTL);
    }
}
