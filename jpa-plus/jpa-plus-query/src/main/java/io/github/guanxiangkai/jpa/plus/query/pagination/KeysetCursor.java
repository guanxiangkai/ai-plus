package io.github.guanxiangkai.jpa.plus.query.pagination;

import io.github.guanxiangkai.jpa.plus.query.context.OrderBy;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 前向分页位置。首页使用 {@link #first(int)}，续页原样传回上页给出的游标。
 * 排序列必须非空并形成唯一全序，例如按创建时间降序、主键升序。
 * 应用须独立验证查询范围、身份与权限，不能用游标代替授权。
 *
 * @param order      上一页的排序列及方向，按比较优先级排列
 * @param lastValues 上一页末行的全部排序值，键为数据库列名
 * @param pageSize   每页数量，需为探测行预留空间
 */
public record KeysetCursor(List<SortKey> order, Map<String, Object> lastValues, int pageSize) {

    public KeysetCursor {
        if (pageSize <= 0 || pageSize == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid keyset page size: " + pageSize);
        }
        order = List.copyOf(order);
        lastValues = Map.copyOf(lastValues);
        var columns = new HashSet<String>();
        for (SortKey key : order) {
            if (!columns.add(key.columnName())) {
                throw new IllegalArgumentException("Duplicate keyset column: " + key.columnName());
            }
        }
        if (!columns.equals(lastValues.keySet())) {
            throw new IllegalArgumentException("Keyset values must match all sort columns");
        }
    }

    /** 游标只保留可传输的列名和方向，不携带实体类或 SQL 片段。 */
    public record SortKey(String columnName, OrderBy.Direction direction) {
        public SortKey {
            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException("Keyset column must not be blank");
            }
            Objects.requireNonNull(direction);
        }
    }

    /** 创建首页游标。 */
    public static KeysetCursor first(int pageSize) {
        return new KeysetCursor(List.of(), Map.of(), pageSize);
    }

    /** 是否为没有前驱记录的首页。 */
    public boolean isFirst() {
        return order.isEmpty();
    }
}
