package me.simpmc.simpmcpunish.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Validation rules of {@link MaintenanceSettings}. */
class MaintenanceSettingsTest {

    @Test
    void acceptsValidBoundaryValues() {
        MaintenanceSettings settings = new MaintenanceSettings(0, 10, 1);

        assertEquals(0, settings.retentionDays());
        assertEquals(10, settings.expiryCheckIntervalSeconds());
        assertEquals(1, settings.pruneBatch());
    }

    @Test
    void rejectsNegativeRetention() {
        assertThrows(IllegalArgumentException.class, () -> new MaintenanceSettings(-1, 60, 500));
    }

    @Test
    void rejectsTooShortExpiryInterval() {
        assertThrows(IllegalArgumentException.class, () -> new MaintenanceSettings(0, 9, 500));
    }

    @Test
    void rejectsNonPositivePruneBatch() {
        assertThrows(IllegalArgumentException.class, () -> new MaintenanceSettings(0, 60, 0));
        assertThrows(IllegalArgumentException.class, () -> new MaintenanceSettings(0, 60, -5));
    }
}