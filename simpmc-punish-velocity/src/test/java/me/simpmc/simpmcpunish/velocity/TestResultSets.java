package me.simpmc.simpmcpunish.velocity;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 用 Mockito 构造“有状态”的 ResultSet：{@code wasNull()} 取决于最后一次读取的列，
 * 这样才能真实复现 JDBC 的 null 标记易失行为。
 */
final class TestResultSets {
    private TestResultSets() {
    }

    static ResultSet of(Map<String, Object> values) throws SQLException {
        ResultSet result = mock(ResultSet.class);
        AtomicReference<String> lastReadColumn = new AtomicReference<>();
        when(result.getString(anyString())).thenAnswer(invocation -> {
            String column = invocation.getArgument(0);
            lastReadColumn.set(column);
            Object value = values.get(column);
            return value == null ? null : String.valueOf(value);
        });
        when(result.getInt(anyString())).thenAnswer(invocation -> {
            String column = invocation.getArgument(0);
            lastReadColumn.set(column);
            Object value = values.get(column);
            return value instanceof Number number ? number.intValue() : 0;
        });
        when(result.getLong(anyString())).thenAnswer(invocation -> {
            String column = invocation.getArgument(0);
            lastReadColumn.set(column);
            Object value = values.get(column);
            return value instanceof Number number ? number.longValue() : 0L;
        });
        when(result.wasNull()).thenAnswer(invocation -> {
            String column = lastReadColumn.get();
            return column != null && values.get(column) == null;
        });
        return result;
    }
}