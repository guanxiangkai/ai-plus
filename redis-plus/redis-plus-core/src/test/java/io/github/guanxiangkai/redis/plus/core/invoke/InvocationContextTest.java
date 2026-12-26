package io.github.guanxiangkai.redis.plus.core.invoke;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link InvocationContext} 单元测试
 */
class InvocationContextTest {

    @Test
    void of_createsContext() throws Exception {
        Object target = "hello";
        Method method = String.class.getMethod("length");
        Object[] args = {};

        InvocationContext ctx = InvocationContext.of(target, method, args);

        assertSame(target, ctx.getTarget());
        assertSame(method, ctx.getMethod());
        assertEquals("length", ctx.getMethodName());
        assertEquals(0, ctx.getArgumentCount());
    }

    @Test
    void of_defensiveCopy() throws Exception {
        Method method = String.class.getMethod("charAt", int.class);
        Object[] args = {42};

        InvocationContext ctx = InvocationContext.of("hello", method, args);

        // 修改原数组不影响 context
        args[0] = 99;
        assertEquals(42, ctx.getArgument(0));
    }

    @Test
    @SuppressWarnings("NullAway")
    void of_nullArgs_becomesEmpty() throws Exception {
        Method method = String.class.getMethod("length");
        InvocationContext ctx = InvocationContext.of("hello", method, null);
        assertEquals(0, ctx.getArgumentCount());
    }

    @Test
    @SuppressWarnings("NullAway")
    void of_nullMethod_throws() {
        assertThrows(NullPointerException.class, () -> InvocationContext.of("hello", null, null));
    }

    @Test
    void getArguments_returnsCopy() throws Exception {
        Method method = String.class.getMethod("charAt", int.class);
        InvocationContext ctx = InvocationContext.of("hello", method, new Object[]{1});

        Object[] a1 = ctx.getArguments();
        Object[] a2 = ctx.getArguments();
        assertNotSame(a1, a2);
        assertEquals(a1[0], a2[0]);
    }

    @Test
    void spelSupport_cachesParsedExpression() throws Exception {
        Method method = TestService.class.getMethod("find", String.class);
        InvocationContext ctx = InvocationContext.of(new TestService(), method, new Object[]{"42"});

        assertEquals("user:42", InvocationContextSpelSupport.resolveToString(ctx, "'user:' + #id"));
        int afterFirst = InvocationContextSpelSupport.cachedExpressionCount();
        assertTrue(afterFirst > 0);
        var other = InvocationContext.of(new TestService(), method, new Object[]{"99"});
        assertEquals("user:99", InvocationContextSpelSupport.resolveToString(other, "'user:' + #id"));
        assertEquals(afterFirst, InvocationContextSpelSupport.cachedExpressionCount());
    }

    @Test
    void spelSupport_boundsDynamicExpressionsAndReparsesEvictedEntries() throws Exception {
        Method method = TestService.class.getMethod("find", String.class);
        var ctx = InvocationContext.of(new TestService(), method, new Object[]{"42"});
        for (int i = 0; i < 600; i++) {
            assertEquals(i + ":42", InvocationContextSpelSupport.resolveToString(ctx, "'" + i + ":' + #id"));
        }
        assertTrue(InvocationContextSpelSupport.cachedExpressionCount() <= 256);
        assertEquals("0:42", InvocationContextSpelSupport.resolveToString(ctx, "'0:' + #id"));
    }

    @Test
    @SuppressWarnings("NullAway")
    void spelSupport_nullExpression_resolvesToEmptyString() throws Exception {
        Method method = TestService.class.getMethod("find", String.class);
        InvocationContext ctx = InvocationContext.of(new TestService(), method, new Object[]{"42"});

        assertEquals("", InvocationContextSpelSupport.resolveToString(ctx, null));
    }

    @Test
    @SuppressWarnings("NullAway")
    void spelSupport_nullEvaluationResult_resolvesToEmptyString() throws Exception {
        Method method = TestService.class.getMethod("find", String.class);
        InvocationContext ctx = InvocationContext.of(new TestService(), method, new Object[]{null});

        assertEquals("", InvocationContextSpelSupport.resolveToString(ctx, "#id"));
    }

    @Test
    @SuppressWarnings("NullAway")
    void resolveKey_nullCustomResolverResult_resolvesToEmptyString() throws Exception {
        Method method = TestService.class.getMethod("find", String.class);
        InvocationContext ctx = InvocationContext.of(new TestService(), method, new Object[]{"42"});

        assertEquals("", InvocationContexts.resolveKey(ctx, "#id", (_, _) -> null));
    }

    static class TestService {
        @SuppressWarnings("unused")
        public String find(String id) {
            return id;
        }
    }
}
