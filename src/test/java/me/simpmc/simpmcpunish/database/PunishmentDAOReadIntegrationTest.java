package me.simpmc.simpmcpunish.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PunishmentDAOReadIntegrationTest extends SqliteTestSupport {
    private static final Instant NOW = Instant.now();

    @BeforeEach
    void setUp() throws Exception {
        this.openDatabase();
    }

    @AfterEach
    void tearDown() throws Exception {
        this.closeDatabase();
    }

    @Test
    void findActiveBanReturnsTheNewestMatchingRow() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW.minus(Duration.ofHours(2)), null));
        int newest = this.insert(playerPunishment(target, "Alice", PunishmentType.TEMPBAN,
                NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(1))));

        Optional<Punishment> found = this.dao.findActiveBan(target, null).join();

        assertTrue(found.isPresent());
        assertEquals(newest, found.get().id());
    }

    @Test
    void findActiveBanMatchesIpBansForTheConnectingIp() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW.minus(Duration.ofHours(2)), null));
        int ipBan = this.insert(ipPunishment(target, "Alice", "198.51.100.9", PunishmentType.BANIP,
                NOW.minus(Duration.ofHours(1)), null));

        Optional<Punishment> found = this.dao.findActiveBan(UUID.randomUUID(), "198.51.100.9").join();

        assertTrue(found.isPresent(), "an IP ban must match even when the UUID does not");
        assertEquals(ipBan, found.get().id());
        assertEquals(PunishmentType.BANIP, found.get().type());
    }

    @Test
    void findActiveBanIgnoresInactiveRows() {
        UUID target = UUID.randomUUID();
        Punishment inactive = playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null).withActive(false);
        this.insert(inactive);

        assertTrue(this.dao.findActiveBan(target, null).join().isEmpty());
    }

    @Test
    void findActiveBanIgnoresRowsWhoseExpiryIsInThePast() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.TEMPBAN,
                NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(1))));

        assertTrue(this.dao.findActiveBan(target, null).join().isEmpty());
    }

    @Test
    void findActiveBanDoesNotMatchPlayerBansOfAnotherUuid() {
        UUID banned = UUID.randomUUID();
        this.insert(playerPunishment(banned, "Alice", PunishmentType.BAN, NOW, null));

        assertTrue(this.dao.findActiveBan(UUID.randomUUID(), null).join().isEmpty());
    }

    @Test
    void findActiveBanTargetByNameIsCaseInsensitive() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null));

        assertEquals(Optional.of(target), this.dao.findActiveBanTargetByName("ALICE").join());
        assertEquals(Optional.of(target), this.dao.findActiveBanTargetByName("alice").join());
    }

    @Test
    void findActiveBanTargetByNameRejectsAmbiguousUuids() {
        this.insert(playerPunishment(UUID.randomUUID(), "Bob", PunishmentType.BAN, NOW, null));
        this.insert(playerPunishment(UUID.randomUUID(), "bob", PunishmentType.BAN, NOW, null));

        CompletionException failure = assertThrows(CompletionException.class,
                () -> this.dao.findActiveBanTargetByName("Bob").join());

        assertInstanceOf(IllegalStateException.class, failure.getCause(),
                "two distinct UUIDs sharing one name must force an explicit UUID unban");
    }

    @Test
    void getActiveBansPageReturnsNewestFirstWithinTheLimit() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW.minus(Duration.ofHours(3)), null));
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(2)), null));
        int third = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(1)), null));
        int newest = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofMinutes(30)), null));

        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(0, 2).join();

        assertEquals(4, page.total());
        assertEquals(2, page.punishments().size());
        assertEquals(NOW.minus(Duration.ofMinutes(30)).toEpochMilli(),
                page.punishments().get(0).createdAt().toEpochMilli());
        assertEquals(newest, page.punishments().get(0).id());
        assertEquals(third, page.punishments().get(1).id());
    }

    @Test
    void getActiveBansPageOffsetPastTheEndReturnsEmptyListButKeepsTotal() {
        UUID target = UUID.randomUUID();
        for (int index = 0; index < 3; ++index) {
            this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                    NOW.minus(Duration.ofHours(3L - index)), null));
        }

        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(50, 10).join();

        assertEquals(3, page.total());
        assertTrue(page.punishments().isEmpty());
    }

    @Test
    void getActiveBansPageOnAnEmptyTableReturnsZeroTotal() {
        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(0, 10).join();

        assertEquals(0, page.total());
        assertTrue(page.punishments().isEmpty());
    }

    @Test
    void getActiveBansPageFiltersByType() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(4)), null));
        this.insert(playerPunishment(target, "Alice", PunishmentType.TEMPBAN,
                NOW.minus(Duration.ofHours(3)), null));
        this.insert(ipPunishment(target, "Alice", "198.51.100.1", PunishmentType.BANIP,
                NOW.minus(Duration.ofHours(2)), null));
        this.insert(ipPunishment(target, "Alice", "198.51.100.2", PunishmentType.TEMPBANIP,
                NOW.minus(Duration.ofHours(1)), null));
        this.insert(playerPunishment(target, "Alice", PunishmentType.MUTE, NOW, null));

        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(0, 10,
                Set.of(PunishmentType.BAN, PunishmentType.TEMPBAN), SortOrder.NEWEST_FIRST).join();

        assertEquals(2, page.total());
        assertEquals(2, page.punishments().size());
        assertTrue(page.punishments().stream()
                .allMatch(punishment -> punishment.type() == PunishmentType.BAN
                        || punishment.type() == PunishmentType.TEMPBAN));
    }

    @Test
    void getActiveBansPageSortsOldestAndNewestFirst() {
        UUID target = UUID.randomUUID();
        int oldest = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(3)), null));
        int middle = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(2)), null));
        int newest = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                NOW.minus(Duration.ofHours(1)), null));
        Set<PunishmentType> types = Set.of(PunishmentType.BAN);

        PunishmentDAO.PunishmentPage oldestFirst =
                this.dao.getActiveBansPage(0, 10, types, SortOrder.OLDEST_FIRST).join();
        PunishmentDAO.PunishmentPage newestFirst =
                this.dao.getActiveBansPage(0, 10, types, SortOrder.NEWEST_FIRST).join();

        assertEquals(List.of(oldest, middle, newest), ids(oldestFirst));
        assertEquals(List.of(newest, middle, oldest), ids(newestFirst));
        assertEquals(3, oldestFirst.total());
        assertEquals(3, newestFirst.total());
    }

    @Test
    void getActiveBansPageOffsetPastEndKeepsTheFilteredTotal() {
        UUID target = UUID.randomUUID();
        for (int index = 0; index < 2; ++index) {
            this.insert(playerPunishment(target, "Alice", PunishmentType.BAN,
                    NOW.minus(Duration.ofHours(2L - index)), null));
        }

        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(50, 10,
                Set.of(PunishmentType.BAN), SortOrder.NEWEST_FIRST).join();

        assertEquals(2, page.total());
        assertTrue(page.punishments().isEmpty());
    }

    @Test
    void getActiveBansPageWithAnEmptyFilterReturnsNothing() {
        this.insert(playerPunishment(UUID.randomUUID(), "Alice", PunishmentType.BAN, NOW, null));

        PunishmentDAO.PunishmentPage page = this.dao.getActiveBansPage(0, 10, Set.of(),
                SortOrder.NEWEST_FIRST).join();

        assertEquals(0, page.total());
        assertTrue(page.punishments().isEmpty());
    }

    private static List<Integer> ids(PunishmentDAO.PunishmentPage page) {
        return page.punishments().stream().map(Punishment::id).toList();
    }

    @Test
    void countBySourceCommandCountsExactSourceAndUuid() {
        UUID target = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        for (int index = 0; index < 2; ++index) {
            this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null, "custom:ban"));
        }
        this.insert(playerPunishment(other, "Bob", PunishmentType.BAN, NOW, null, "custom:ban"));
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null, "custom:mute"));

        assertEquals(2, this.dao.countBySourceCommand(target, "custom:ban").join());
        assertEquals(0, this.dao.countBySourceCommand(target, "custom:kick").join());
    }
}
