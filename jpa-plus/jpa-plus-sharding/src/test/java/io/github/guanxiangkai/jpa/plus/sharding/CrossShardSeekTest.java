package io.github.guanxiangkai.jpa.plus.sharding;

import io.github.guanxiangkai.jpa.plus.sharding.rule.ShardingRule;
import io.github.guanxiangkai.jpa.plus.sharding.spi.CrossShardQueryExecutor;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CrossShardSeekTest {

    private static final ShardingRule RULE = new ShardingRule("orders", 2, 4, "db_{index}", "t_{index}", null);
    private final CrossShardQueryExecutor sequential = new CrossShardQueryExecutor.SequentialCrossShardQueryExecutor();

    @Test
    void mergesTiedTimesAndLocalIdsInBothDirectionsWithOneBoundedReadPerShard() throws Exception {
        var parallel = new CrossShardQueryExecutor.ParallelCrossShardQueryExecutor(3);
        var rows = IntStream.range(0, 8).boxed()
                .flatMap(shard -> IntStream.range(0, shard * 4).mapToObj(id ->
                        new Key(id / 3, "db_" + shard / 4, "t_" + shard % 4, id)))
                .toList();
        Comparator<Key> ascending = Comparator.comparingInt(Key::time).thenComparing(Key::db)
                .thenComparing(Key::table).thenComparingInt(Key::id);
        for (var order : List.of(ascending, ascending.reversed())) {
            for (var executor : List.of(sequential, parallel)) {
                List<Key> actual = new ArrayList<>();
                Optional<Key> cursor = Optional.empty();
                int pages = 0;
                do {
                    var calls = new AtomicInteger();
                    var page = executor.executeSeek(RULE, (target, after, limit) -> {
                        assertEquals(8, limit);
                        calls.incrementAndGet();
                        return rows.stream()
                                .filter(k -> k.db().equals(target.db()) && k.table().equals(target.table()))
                                .filter(k -> after.isEmpty() || order.compare(k, after.get()) > 0)
                                .sorted(order).limit(limit).toList();
                    }, (Key k) -> k, order, cursor, 7);
                    assertEquals(8, calls.get());
                    actual.addAll(page.content());
                    cursor = page.nextCursor();
                    if (cursor.isPresent()) assertEquals(actual.getLast(), cursor.get());
                    assertTrue(++pages <= 16);
                } while (cursor.isPresent());
                assertEquals(rows.stream().sorted(order).toList(), actual);
            }
        }
    }

    @Test
    void refusesOverfetchDuplicatesUnsortedOrStaleRowsAndPropagatesFailures() {
        var one = new ShardingRule("orders", 1, 1, "db", "t", null);
        assertThrows(IllegalStateException.class, () -> read(one, List.of(1, 2, 3)));
        assertThrows(IllegalStateException.class, () -> read(one, List.of(2, 1)));
        assertThrows(IllegalStateException.class, () -> read(one, List.of(0)));
        assertThrows(IllegalStateException.class, () -> read(RULE, List.of(1)));
        assertThrows(IOException.class, () -> sequential.executeSeek(one, (target, after, limit) -> {
            throw new IOException();
        }, (Integer i) -> i, Integer::compare, Optional.empty(), 1));
        assertThrows(IllegalArgumentException.class, () -> sequential.executeSeek(one,
                (t, c, n) -> List.of(1), (Integer i) -> i, Integer::compare, Optional.empty(), Integer.MAX_VALUE));
    }

    private void read(ShardingRule rule, List<Integer> rows) throws Exception {
        sequential.executeSeek(rule, (target, after, limit) -> rows, (Integer i) -> i,
                Integer::compare, Optional.of(0), 1);
    }

    private record Key(int time, String db, String table, int id) {}
}
