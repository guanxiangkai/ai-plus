package io.github.guanxiangkai.jpa.plus.query.executor;

import io.github.guanxiangkai.jpa.plus.core.exception.JpaPlusException;
import io.github.guanxiangkai.jpa.plus.query.ast.And;
import io.github.guanxiangkai.jpa.plus.query.ast.Eq;
import io.github.guanxiangkai.jpa.plus.query.ast.Gt;
import io.github.guanxiangkai.jpa.plus.query.ast.Lt;
import io.github.guanxiangkai.jpa.plus.query.ast.Or;
import io.github.guanxiangkai.jpa.plus.query.context.QueryContext;
import io.github.guanxiangkai.jpa.plus.query.pagination.KeysetCursor;
import io.github.guanxiangkai.jpa.plus.query.wrapper.QueryWrapper;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeysetPaginationTest {

    private final CapturingExecutor executor = new CapturingExecutor();

    @Test
    void requiresUnambiguousOrderBeforeRunningEvenTheFirstQuery() {
        var wrapper = QueryWrapper.from(Row.class);
        var first = KeysetCursor.first(1);
        assertThatThrownBy(() -> executor.pageKeyset(wrapper, first))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("orderBy");
        wrapper.orderByAsc(Row::getId).orderByDesc(Row::getId);
        assertThatThrownBy(() -> executor.pageKeyset(wrapper, first))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("id");
        assertThat(executor.context).isNull();
        assertThatThrownBy(() -> KeysetCursor.first(Integer.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mixedDirectionsPreserveFiltersAndNeverModifyTheCallersWrapper() {
        var wrapper = ordered().eq(Row::getStatus, 3);
        var filter = wrapper.buildCondition();
        executor.rows = List.of(new Row(50L, 1L), new Row(50L, 2L));
        var first = executor.pageKeyset(wrapper, KeysetCursor.first(1));
        assertThat(first.hasNext()).isTrue();
        assertThat(first.nextCursor().lastValues()).containsEntry("event_ts", 50L).containsEntry("id", 1L);
        executor.rows = List.of(new Row(50L, 2L));
        var last = executor.pageKeyset(wrapper, first.nextCursor());
        assertThat(last.hasNext()).isFalse();
        var runtime = executor.context.runtime();
        var time = runtime.orderBys().getFirst().column();
        var id = runtime.orderBys().getLast().column();
        assertThat(runtime.where()).isEqualTo(new And(filter,
                new Or(new Lt(time, 50L), new And(new Eq(time, 50L), new Gt(id, 1L)))));
        assertThat(runtime.rows()).isEqualTo(2);
        assertThat(wrapper.buildCondition()).isEqualTo(filter);
        assertThat(wrapper.buildContext().runtime().rows()).isNull();
    }

    @Test
    void cursorMustMatchAllColumnsInOrderAndDirection() {
        executor.rows = List.of(new Row(50L, 1L), new Row(50L, 2L));
        var cursor = executor.pageKeyset(ordered(), KeysetCursor.first(1)).nextCursor();
        var previous = executor.context;
        var incomplete = QueryWrapper.from(Row.class).orderByDesc(Row::getTime);
        var reversed = QueryWrapper.from(Row.class).orderByAsc(Row::getTime).orderByAsc(Row::getId);
        var reordered = QueryWrapper.from(Row.class).orderByAsc(Row::getId).orderByDesc(Row::getTime);
        for (var wrapper : List.of(incomplete, reversed, reordered)) {
            assertThatThrownBy(() -> executor.pageKeyset(wrapper, cursor))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(executor.context).isSameAs(previous);
    }

    @Test
    void rejectsNullAndDuplicateKeysIncludingTheProbeRow() {
        executor.rows = List.of(new Row(null, 2L));
        assertThatThrownBy(() -> executor.pageKeyset(ordered(), KeysetCursor.first(1)))
                .isInstanceOf(JpaPlusException.class).hasMessageContaining("event_ts");
        executor.rows = List.of(new Row(50L, 1L), new Row(50L, 1L));
        assertThatThrownBy(() -> executor.pageKeyset(ordered(), KeysetCursor.first(1)))
                .isInstanceOf(JpaPlusException.class).hasMessageContaining("unique");
    }

    private QueryWrapper<Row> ordered() {
        return QueryWrapper.from(Row.class).orderByDesc(Row::getTime).orderByAsc(Row::getId);
    }

    private record Row(@Column(name = "event_ts") Long time, Long id) {
        public Long getTime() { return time; }
        public Long getId() { return id; }
        public int getStatus() { return 3; }
    }

    private static final class CapturingExecutor extends DefaultQueryExecutor {
        private QueryContext context;
        private List<Row> rows = List.of();

        private CapturingExecutor() {
            super(null, null, null);
        }

        @Override
        public <T> List<T> list(QueryContext context, Class<T> resultType) {
            this.context = context;
            return rows.stream().map(resultType::cast).toList();
        }
    }
}
