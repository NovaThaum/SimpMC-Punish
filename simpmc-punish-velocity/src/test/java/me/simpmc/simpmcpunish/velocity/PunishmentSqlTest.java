package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class PunishmentSqlTest {
    private static final long NOW = 1_700_000_000_000L;

    @Test
    void nameSearchUsesBoundParametersAndKeysetOrdering() {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of("query", "St%ve"), 30);

        PunishmentSql.Query query = PunishmentSql.filtered(filter, NOW, filter.limit());

        assertTrue(query.sql().startsWith("SELECT * FROM punishments WHERE 1 = 1"));
        assertTrue(query.sql().contains("target_name_lower LIKE ? ESCAPE '\\\\'"));
        assertTrue(query.sql().contains("target_uuid = ?"));
        assertTrue(query.sql().contains("target_ip = ?"));
        assertTrue(query.sql().endsWith("ORDER BY id DESC LIMIT ?"));
        // 用户输入永远以参数形式绑定，绝不拼进 SQL 文本。
        assertFalse(query.sql().contains("St%ve"));
        assertEquals("St%ve", query.parameters().get(1));
        assertEquals("%st\\%ve%", query.parameters().get(0));
        assertEquals(null, query.parameters().get(2));
        assertEquals(30, query.parameters().get(query.parameters().size() - 1));
    }

    @Test
    void ipSearchIsExactAndNormalized() {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of("ip", "::ffff:192.0.2.1"), 30);

        PunishmentSql.Query query = PunishmentSql.filtered(filter, NOW, filter.limit());

        assertTrue(query.sql().contains("target_ip = ?"));
        assertEquals("192.0.2.1", query.parameters().get(0));
    }

    @Test
    void statusClausesMatchPanelSemantics() {
        String active = PunishmentSql.filtered(filter(Map.of("status", "active")), NOW, 30).sql();
        String expired = PunishmentSql.filtered(filter(Map.of("status", "expired")), NOW, 30).sql();
        String removed = PunishmentSql.filtered(filter(Map.of("status", "removed")), NOW, 30).sql();
        String any = PunishmentSql.filtered(filter(Map.of()), NOW, 30).sql();

        assertTrue(active.contains("active = 1 AND (expires_at IS NULL OR expires_at > ?)"));
        // 自然过期记录会保留在表中并被标记为 active=0，因此 EXPIRED 只看到期时间。
        assertTrue(expired.contains("expires_at IS NOT NULL AND expires_at <= ?"));
        assertFalse(expired.contains("active = 1"));
        assertTrue(removed.contains("active = 0 AND (expires_at IS NULL OR expires_at > ?)"));
        assertFalse(any.contains("active = 1"));
        assertFalse(any.contains("active = 0"));
    }

    @Test
    void activeStatusBindsTheCurrentTimestamp() {
        PunishmentSql.Query query = PunishmentSql.filtered(filter(Map.of("status", "active")), NOW, 30);

        assertEquals(NOW, query.parameters().get(0));
    }

    @Test
    void typeFilterUsesEnumNamesAsPlaceholders() {
        PunishmentQueryFilter filter = filter(Map.of("type", "BAN,TEMPBANIP"));

        PunishmentSql.Query query = PunishmentSql.filtered(filter, NOW, 30);

        assertTrue(query.sql().contains("type IN (?, ?)"));
        assertTrue(query.parameters().containsAll(List.of("BAN", "TEMPBANIP")));
        // 类型名来自枚举而不是原始请求字符串。
        assertFalse(query.parameters().contains("ban,tempbanip"));
    }

    @Test
    void beforeIdAddsKeysetPredicate() {
        PunishmentSql.Query query = PunishmentSql.filtered(filter(Map.of("beforeId", "120")), NOW, 30);

        assertTrue(query.sql().contains("id < ?"));
        assertTrue(query.parameters().contains(120L));
    }

    @Test
    void rowLimitIsClampedForExports() {
        PunishmentSql.Query query = PunishmentSql.filtered(filter(Map.of()), NOW, 999_999);

        assertEquals(PunishmentQueryFilter.MAX_EXPORT_ROWS,
                query.parameters().get(query.parameters().size() - 1));
        assertEquals(1, PunishmentSql.clampRows(0));
        assertEquals(PunishmentQueryFilter.MAX_EXPORT_ROWS,
                PunishmentSql.clampRows(PunishmentQueryFilter.MAX_EXPORT_ROWS * 2));
    }

    @Test
    void parametersAreBoundInOrder() throws Exception {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of(
                "query", "Steve",
                "status", "expired",
                "type", "BAN",
                "beforeId", "9",
                "limit", "20"), 30);
        PunishmentSql.Query query = PunishmentSql.filtered(filter, NOW, filter.limit());
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);

        PunishmentSql.bind(statement, query.parameters());

        for (int index = 1; index <= query.parameters().size(); index++) {
            int position = index;
            Object value = query.parameters().get(index - 1);
            if (value == null) {
                Mockito.verify(statement).setObject(position, null);
            } else if (value instanceof Long longValue) {
                Mockito.verify(statement).setLong(position, longValue);
            } else if (value instanceof Integer intValue) {
                Mockito.verify(statement).setInt(position, intValue);
            } else {
                Mockito.verify(statement).setString(position, String.valueOf(value));
            }
        }
    }

    @Test
    void setOfTypesIsBoundViaFilterTypeNames() {
        PunishmentQueryFilter filter = new PunishmentQueryFilter(null, null,
                PunishmentQueryFilter.Status.ANY, Set.of(PunishmentKind.KICK), 0L, 10);

        assertEquals(List.of("KICK"), filter.typeNames());
    }

    private static PunishmentQueryFilter filter(Map<String, String> parameters) {
        return PunishmentQueryFilter.parse(parameters, 30);
    }
}
