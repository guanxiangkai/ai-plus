import io.github.guanxiangkai.jpa.plus.field.dict.model.DictTranslateItem;
import io.github.guanxiangkai.jpa.plus.starter.dict.CachedDictProvider;
import io.github.guanxiangkai.redis.plus.core.invoke.InvocationContext;
import io.github.guanxiangkai.redis.plus.core.invoke.InvocationContextSpelSupport;
import io.github.guanxiangkai.redis.plus.core.redis.RedisBackend;
import io.github.guanxiangkai.redis.plus.core.script.DefaultRedisScriptExecutor;
import io.github.guanxiangkai.web.plus.core.annotation.DictField;
import io.github.guanxiangkai.web.plus.dict.DictTranslator;
import io.github.guanxiangkai.web.plus.dict.RedisDictStore;
import org.HdrHistogram.Histogram;
import org.springframework.data.redis.core.script.RedisScript;

import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

/** 独立进程基准。只调用公共入口，不连接外部服务。 */
public final class CacheBench {
    private static final int HOT = 32;
    private static final int WIDE = 8192;
    private final LongAdder loads = new LongAdder();
    private final Semaphore connections = new Semaphore(8);
    private final CachedDictProvider dict;
    private final Supplier<IntPredicate> operation;
    private final int keys;
    private final boolean wave;

    CacheBench(String name) throws Exception {
        wave = name.equals("dict-wave");
        keys = wave ? 1 : name.endsWith("-wide") ? WIDE : HOT;
        String[] values = new String[keys];
        for (int i = 0; i < keys; i++) values[i] = "d" + i;
        dict = new CachedDictProvider(this::load, 300);
        operation = switch (name) {
            case "dict-hot", "dict-wide", "dict-wave" ->
                () -> i -> dict.getItems(values[i]).getFirst().dictCode().equals(values[i]);
            case "spel-hot", "spel-wide" -> {
                var method = CacheBench.class.getMethod("input", String.class);
                var context = InvocationContext.of(this, method, new Object[]{"v"});
                String[] expressions = new String[keys];
                for (int i = 0; i < keys; i++) expressions[i] = "#p0 + '" + values[i] + "'";
                yield () -> i -> InvocationContextSpelSupport.resolveToString(context, expressions[i])
                    .equals("v" + values[i]);
            }
            case "lua-hot", "lua-wide" -> {
                var executor = new DefaultRedisScriptExecutor(new LocalBackend());
                String[] scripts = new String[keys];
                for (int i = 0; i < keys; i++) scripts[i] = "return ARGV[1] -- " + values[i];
                yield () -> i -> scripts[i].equals(executor.execute(scripts[i], String.class, List.of()));
            }
            case "web-hot" -> {
                var translator = new DictTranslator(new RedisDictStore(null, null, null) {
                    public String translate(String type, String value) {
                        return "status".equals(type) ? value : null;
                    }
                });
                yield () -> {
                    var row = new Row();
                    return i -> {
                        row.code = values[i];
                        row.label = null;
                        return values[i].equals(translator.translate(row).label);
                    };
                };
            }
            default -> throw new IllegalArgumentException(name);
        };
    }

    public String input(String value) { return value; }

    private static final class Row {
        @DictField(type = "status", labelField = "label")
        String code;
        String label;
    }

    private static final class LocalBackend implements RedisBackend {
        public String get(String key) { throw new UnsupportedOperationException(); }
        public void set(String key, String value, Duration ttl) { throw new UnsupportedOperationException(); }
        public Boolean delete(String key) { throw new UnsupportedOperationException(); }
        public Long getExpireMillis(String key) { throw new UnsupportedOperationException(); }
        public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            return script.getResultType().cast(script.getScriptAsString());
        }
    }

    private List<DictTranslateItem> load(String key) {
        loads.increment();
        if (wave) {
            connections.acquireUninterruptibly();
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } finally {
                connections.release();
            }
        }
        var items = new ArrayList<DictTranslateItem>(8);
        for (int i = 0; i < 8; i++) items.add(new DictTranslateItem(key, "v" + i, key + i, null, i));
        return items;
    }

    private record Stats(Histogram latency, long duration, long loads, long collections, long gcMs) {}

    // 同步冷启动按完整轮次计时。计入总耗时的屏障等待不计入单次缓存调用延迟。
    private Stats sample(int threads, long millis, int waves) throws Exception {
        var gate = new CountDownLatch(1);
        var ready = new CountDownLatch(threads);
        var startWave = new CyclicBarrier(threads, () -> dict.invalidate("d0"));
        var tasks = new ArrayList<Future<Histogram>>();
        long[] window = new long[1];
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int worker = 0; worker < threads; worker++) {
                int id = worker;
                tasks.add(pool.submit(() -> {
                    var hist = new Histogram(10_000_000_000L, 2);
                    var op = operation.get();
                    int random = 123457 + 7919 * id;
                    ready.countDown();
                    gate.await();
                    for (long n = 0; wave ? n < waves : true; n++) {
                        if (wave) startWave.await(5, TimeUnit.SECONDS);
                        random ^= random << 13;
                        random ^= random >>> 17;
                        random ^= random << 5;
                        int index = random & (keys - 1);
                        long before = System.nanoTime();
                        if (!wave && before >= window[0]) break;
                        if (!op.test(index)) throw new AssertionError("invalid result");
                        hist.recordValue(System.nanoTime() - before);
                    }
                    return hist;
                }));
            }
            if (!ready.await(10, TimeUnit.SECONDS)) {
                gate.countDown();
                throw new IllegalStateException("start timeout");
            }
            loads.reset();
            long count = gc(false), pause = gc(true);
            long start = System.nanoTime();
            window[0] = start + TimeUnit.MILLISECONDS.toNanos(millis);
            gate.countDown();
            for (var task : tasks) task.get(2, TimeUnit.MINUTES);
            long elapsed = System.nanoTime() - start;
            long collections = gc(false) - count, gcMs = gc(true) - pause;
            var total = new Histogram(10_000_000_000L, 2);
            for (var task : tasks) total.add(task.get());
            if (total.getTotalCount() == 0 || (wave && total.getTotalCount() != (long) threads * waves))
                throw new AssertionError("incomplete sample");
            return new Stats(total, elapsed, loads.sum(), collections, gcMs);
        }
    }

    private static long gc(boolean time) {
        long result = 0;
        for (var bean : ManagementFactory.getGarbageCollectorMXBeans())
            result += time ? bean.getCollectionTime() : bean.getCollectionCount();
        return result;
    }

    private static long peakKiB() throws Exception {
        for (String line : Files.readAllLines(Path.of("/proc/self/status")))
            if (line.startsWith("VmHWM:")) return Long.parseLong(line.trim().split("\\s+")[1]);
        throw new IllegalStateException("VmHWM missing");
    }

    public static void main(String[] args) throws Exception {
        String name = args[0];
        int threads = Integer.parseInt(args[1]);
        var test = new CacheBench(name);
        var init = test.operation.get();
        for (int i = 0; i < test.keys; i++) if (!init.test(i)) throw new AssertionError();
        test.sample(threads, Long.parseLong(args[2]), Integer.parseInt(args[4]));
        var result = test.sample(threads, Long.parseLong(args[3]), Integer.parseInt(args[5]));
        long peak = peakKiB();
        Thread.sleep(150);
        System.gc();
        Thread.sleep(100);
        long live = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        Reference.reachabilityFence(test);
        var h = result.latency();
        System.out.printf(Locale.ROOT, "RESULT,%s,%d,%d,%d,%d,%.2f,%d,%d,%d,%d,%d,%d,%d,%d%n",
            name, threads, test.keys, h.getTotalCount(), result.duration(),
            h.getTotalCount() * 1e9 / result.duration(), h.getValueAtPercentile(50),
            h.getValueAtPercentile(95), h.getValueAtPercentile(99), peak, live,
            result.loads(), result.collections(), result.gcMs());
    }
}
