package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VelocityPunishmentRepositoryTest {
    @Test
    void limitIsClampedTo1Through100() {
        assertEquals(1, VelocityPunishmentRepository.clampLimit(Integer.MIN_VALUE));
        assertEquals(1, VelocityPunishmentRepository.clampLimit(0));
        assertEquals(1, VelocityPunishmentRepository.clampLimit(1));
        assertEquals(50, VelocityPunishmentRepository.clampLimit(50));
        assertEquals(100, VelocityPunishmentRepository.clampLimit(100));
        assertEquals(100, VelocityPunishmentRepository.clampLimit(101));
        assertEquals(100, VelocityPunishmentRepository.clampLimit(Integer.MAX_VALUE));
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertEquals("50\\%\\_x\\\\y", VelocityPunishmentRepository.escapeLike("50%_x\\y"));
        assertEquals("Steve", VelocityPunishmentRepository.escapeLike("Steve"));
    }

    @Test
    void ipLikeQueriesAreDetected() {
        assertTrue(VelocityPunishmentRepository.looksLikeIp("192.0.2.1"));
        assertTrue(VelocityPunishmentRepository.looksLikeIp("::1"));
        assertTrue(VelocityPunishmentRepository.looksLikeIp("2001:db8::1"));
        assertTrue(VelocityPunishmentRepository.looksLikeIp("::ffff:192.0.2.1"));
        assertFalse(VelocityPunishmentRepository.looksLikeIp("256.0.0.1"));
        assertFalse(VelocityPunishmentRepository.looksLikeIp("1.2.3"));
        assertFalse(VelocityPunishmentRepository.looksLikeIp("Steve"));
        assertFalse(VelocityPunishmentRepository.looksLikeIp("abc:def"));
        assertFalse(VelocityPunishmentRepository.looksLikeIp(null));
    }
}