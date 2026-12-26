package io.github.guanxiangkai.jpa.plus.starter.dict;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import io.github.guanxiangkai.jpa.plus.field.dict.model.DictTranslateItem;
import io.github.guanxiangkai.jpa.plus.field.dict.spi.DictProvider;
import org.springframework.context.ApplicationListener;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

/**
 * 带 TTL 缓存的字典数据提供者装饰器
 *
 * <p>包装用户实现的 {@link DictProvider}，在应用层缓存字典数据，减少对数据库或 RPC 的重复调用。
 * 缓存项在超过 TTL 后下次访问时懒惰刷新（Lazy-Refresh）。</p>
 *
 * <h3>主动失效（Spring 事件）</h3>
 * <p>实现 {@link ApplicationListener}&lt;{@link DictCacheEvictEvent}&gt;，
 * 当业务方发布 {@link DictCacheEvictEvent} 时立即清除指定（或全部）缓存条目，
 * 无需等待 TTL 超期，适合字典数据发生变更后需要即时生效的场景。</p>
 *
 * <pre>{@code
 * // 失效单条字典
 * eventPublisher.publishEvent(DictCacheEvictEvent.of(this, "sys_user_sex"));
 *
 * // 失效全部字典缓存
 * eventPublisher.publishEvent(DictCacheEvictEvent.evictAll(this));
 * }</pre>
 *
 * <h3>配置方式</h3>
 * <pre>{@code
 * jpa-plus:
 *   dict:
 *     cache:
 *       enabled: true          # 默认 true（存在 DictProvider 时自动启用）
 *       ttl-seconds: 300       # 缓存有效期，默认 300 秒
 *       maximum-size: 1024     # 每个提供者可保留的字典编码数
 * }</pre>
 *
 * <h3>设计说明</h3>
 * <ul>
 *   <li>使用 Caffeine 限制容量，非正 TTL 或零容量时不缓存</li>
 *   <li>到期后下次访问才刷新（Lazy-Refresh），避免后台线程复杂性</li>
 *   <li>通过 Spring 事件实现主动失效，不引入 Redis 等外部依赖</li>
 *   <li>多节点场景：消费 MQ 消息后在本地 {@code publishEvent} 即可实现集群失效</li>
 * </ul>
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
public class CachedDictProvider implements DictProvider, ApplicationListener<DictCacheEvictEvent> {

    private final DictProvider delegate;
    private final AsyncCache<String, List<DictTranslateItem>> cache;
    private final boolean enabled;

    public CachedDictProvider(DictProvider delegate, long ttlSeconds) {
        this(delegate, ttlSeconds, Integer.parseInt(System.getProperty("jpa-plus.dict.cache.maximum-size", "1024")));
    }

    /**
     * 按提供者设置缓存容量，零表示直接访问数据源。容量按字典编码计数。
     *
     * @throws IllegalArgumentException 容量为负数时抛出
     */
    public CachedDictProvider(DictProvider delegate, long ttlSeconds, int maximumSize) {
        this(delegate, ttlSeconds, maximumSize, Ticker.systemTicker());
    }

    CachedDictProvider(DictProvider delegate, long ttlSeconds, int maximumSize, Ticker ticker) {
        this.delegate = delegate;
        this.enabled = ttlSeconds > 0 && maximumSize > 0;
        this.cache = Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .ticker(ticker)
                .expireAfterWrite(Math.max(0L, ttlSeconds), TimeUnit.SECONDS)
                .buildAsync();
    }

    @Override
    public List<DictTranslateItem> getItems(String dictCode) {
        if (!enabled) {
            return delegate.getItems(dictCode);
        }
        var current = cache.getIfPresent(dictCode);
        if (current != null) {
            return await(current);
        }
        // 只在缓存原子操作中登记加载，实际访问在锁外的调用线程，保留事务和租户上下文。
        var pending = new CompletableFuture<List<DictTranslateItem>>();
        var winner = cache.get(dictCode, (code, executor) -> pending);
        if (winner != pending) {
            return await(winner);
        }
        try {
            var items = delegate.getItems(dictCode);
            // 失效事件可能已经移除了本次加载，不能把旧结果再次写入缓存。
            pending.complete(items);
            return items;
        } catch (RuntimeException | Error failure) {
            cache.asMap().remove(dictCode, pending);
            pending.completeExceptionally(failure);
            throw failure;
        }
    }

    private static List<DictTranslateItem> await(CompletableFuture<List<DictTranslateItem>> future) {
        try {
            return future.join();
        } catch (CompletionException exception) {
            if (exception.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (exception.getCause() instanceof Error cause) {
                throw cause;
            }
            throw exception;
        }
    }

    /**
     * 监听 {@link DictCacheEvictEvent}，收到事件后立即清除对应缓存。
     *
     * <p>无 dictCode（{@code evictAll}）时清除全部缓存；
     * 有 dictCode 时仅清除该编码的缓存条目。</p>
     */
    @Override
    public void onApplicationEvent(DictCacheEvictEvent event) {
        event.getDictCode().ifPresentOrElse(
                this::invalidate,
                this::invalidateAll
        );
    }

    /**
     * 清除指定字典编码的缓存
     */
    public void invalidate(String dictCode) {
        cache.asMap().remove(dictCode);
    }

    /**
     * 清除所有缓存
     */
    public void invalidateAll() {
        cache.asMap().clear();
    }
}
