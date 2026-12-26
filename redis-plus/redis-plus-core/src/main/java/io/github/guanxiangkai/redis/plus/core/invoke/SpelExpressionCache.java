package io.github.guanxiangkai.redis.plus.core.invoke;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;

import java.util.concurrent.atomic.AtomicIntegerArray;

/** 满载后优先缓存重复出现的表达式，避免一次性输入反复触发写入和淘汰。 */
final class SpelExpressionCache {

    private final SpelExpressionParser parser = new SpelExpressionParser();
    private final LoadingCache<String, Expression> expressions;
    private final int maximumSize;
    private final AtomicIntegerArray recentMisses;

    SpelExpressionCache(int maximumSize) {
        this.maximumSize = maximumSize;
        this.expressions = Caffeine.newBuilder().maximumSize(maximumSize).build(parser::parseExpression);
        // 只存最近未命中的哈希值，最多 256 个 int，不保留输入或求值上下文。
        this.recentMisses = new AtomicIntegerArray(Integer.highestOneBit(Math.min(maximumSize, 256)));
    }

    Expression get(String source) {
        if (maximumSize == 0) {
            return parser.parseExpression(source);
        }
        Expression cached = expressions.getIfPresent(source);
        if (cached != null) {
            return cached;
        }
        if (expressions.estimatedSize() >= maximumSize) {
            int hash = source.hashCode();
            int slot = (hash ^ (hash >>> 16)) & (recentMisses.length() - 1);
            // 碰撞只影响是否尝试缓存。解析和查找始终使用完整表达式。
            if (recentMisses.getAndSet(slot, hash) != hash) {
                return parser.parseExpression(source);
            }
        }
        return expressions.get(source);
    }

    int size() {
        expressions.cleanUp();
        return Math.toIntExact(expressions.estimatedSize());
    }
}
