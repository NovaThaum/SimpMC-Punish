package me.simpmc.simpmcpunish.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** Pure tests for {@link PunishmentDAO#normalizeIp(String)}. */
class PunishmentDAOIpNormalizationTest {
    @Test
    void unwrapsIpv4MappedIpv6Addresses() {
        assertEquals("192.0.2.1", PunishmentDAO.normalizeIp("::FFFF:192.0.2.1"));
    }

    @Test
    void lowercasesIpv6Addresses() {
        assertEquals("2001:db8::abcd", PunishmentDAO.normalizeIp("2001:DB8::ABCD"));
    }

    @Test
    void keepsPlainAddressesAndNull() {
        assertEquals("192.0.2.1", PunishmentDAO.normalizeIp("192.0.2.1"));
        assertNull(PunishmentDAO.normalizeIp(null));
    }
}