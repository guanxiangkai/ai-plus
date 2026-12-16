package io.github.guanxiangkai.jpa.plus.query.executor;

import io.github.guanxiangkai.jpa.plus.core.exception.JpaPlusException;
import io.github.guanxiangkai.jpa.plus.core.util.NamingUtils;
import io.github.guanxiangkai.jpa.plus.core.util.ReflectionUtils;
import io.github.guanxiangkai.jpa.plus.query.context.OrderBy;
import io.github.guanxiangkai.jpa.plus.query.pagination.KeysetCursor;
import io.github.guanxiangkai.jpa.plus.query.pagination.KeysetCursor.SortKey;
import jakarta.persistence.Column;
import jakarta.persistence.Id;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每次查询只解析一次排序列，读取字段复用框架的访问器缓存。 */
final class KeysetCursorExtractor {

    private final List<SortKey> order;
    private final Map<String, Field> fields = new LinkedHashMap<>();

    KeysetCursorExtractor(Class<?> type, List<OrderBy> orderBys) {
        if (orderBys.isEmpty()) {
            throw new IllegalArgumentException("Keyset pagination requires orderBy");
        }
        order = orderBys.stream().map(o -> new SortKey(o.column().columnName(), o.direction())).toList();
        var required = new HashSet<String>();
        var mapped = new LinkedHashMap<String, Field>();
        for (Field field : ReflectionUtils.getHierarchyFields(type)) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
            Column column = field.getAnnotation(Column.class);
            String name = column != null && !column.name().isEmpty()
                    ? column.name() : NamingUtils.camelToSnake(field.getName());
            mapped.putIfAbsent(name, field);
            if (field.isAnnotationPresent(Id.class)) required.add(name);
        }
        for (SortKey key : order) {
            String name = key.columnName();
            Field field = mapped.get(name);
            if (field == null) {
                throw new JpaPlusException("Cannot extract keyset cursor field '" + NamingUtils.snakeToCamel(name)
                        + "' from " + type.getName());
            }
            if (fields.putIfAbsent(name, field) != null) {
                throw new IllegalArgumentException("Duplicate keyset column: " + name);
            }
        }
        if (!fields.keySet().containsAll(required)) {
            throw new IllegalArgumentException("Keyset orderBy must include all @Id fields");
        }
    }

    void validate(KeysetCursor cursor) {
        if (!cursor.isFirst() && !order.equals(cursor.order())) {
            throw new IllegalArgumentException("Keyset orderBy differs from the cursor");
        }
    }

    /** 同时检查探测行，避免相同排序键横跨页边界时丢行。 */
    KeysetCursor nextCursor(List<?> rows, KeysetCursor cursor) {
        int size = cursor.pageSize();
        Map<String, Object> previous = cursor.lastValues();
        KeysetCursor next = KeysetCursor.first(size);
        int count = 0;
        for (Object row : rows) {
            Map<String, Object> values = read(row);
            if (values.equals(previous)) {
                throw new JpaPlusException("Keyset sort keys must be unique");
            }
            if (++count == size && rows.size() > size) {
                next = new KeysetCursor(order, values, size);
            }
            previous = values;
        }
        return next;
    }

    private Map<String, Object> read(Object row) {
        Map<String, Object> values = new LinkedHashMap<>();
        fields.forEach((name, field) -> {
            Object value = ReflectionUtils.getFieldValue(row, field);
            if (value == null) {
                throw new JpaPlusException("Keyset sort field must be non-null: " + name);
            }
            values.put(name, value);
        });
        return values;
    }
}
