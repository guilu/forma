package dev.diegobarrioh.forma.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.PantryRepository;
import dev.diegobarrioh.forma.application.StoredPantryItem;
import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Persistence tests for {@link JdbcPantryRepository} (issue #307): upsert (insert + update),
 * delete, nullable expiry, and strict owner isolation (ADR-012).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:jdbc_pantry_repo_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class JdbcPantryRepositoryTest {

  private static final UUID USER_A = LegacyUserBootstrap.PLACEHOLDER_USER_ID;
  private static final Instant T1 = Instant.parse("2026-07-06T08:00:00Z");
  private static final Instant T2 = Instant.parse("2026-07-08T10:00:00Z");

  @Autowired private PantryRepository repository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  void upsertsUpdatesDeletesAndIsolatesByOwner() {
    UUID userB = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'hash', 'USER')",
        userB,
        "pantry-other@forma.test");

    PantryItem autoWhey =
        new PantryItem(
            "whey-protein",
            new BigDecimal("810.0"),
            LocalDate.of(2026, 7, 6),
            null,
            PantryItemSource.AUTO,
            PantryConsumptionSource.DIARY);
    StoredPantryItem inserted = repository.upsert(USER_A, autoWhey, T1);
    assertThat(inserted.item()).isEqualTo(autoWhey);
    assertThat(inserted.item().consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);

    // El otro usuario no ve la despensa de USER_A y tiene la suya propia.
    assertThat(repository.findAllByOwner(userB)).isEmpty();
    PantryItem userBCheese =
        new PantryItem(
            "fresh-cheese",
            new BigDecimal("250.0"),
            LocalDate.of(2026, 7, 6),
            LocalDate.of(2026, 7, 16),
            PantryItemSource.MANUAL);
    repository.upsert(userB, userBCheese, T1);
    assertThat(repository.findAllByOwner(USER_A))
        .extracting(s -> s.item().foodId())
        .containsExactly("whey-protein");

    // Upsert actualiza la misma fila (mismo id) cuando cambia la cantidad o el origen.
    PantryItem manualWhey =
        new PantryItem(
            "whey-protein",
            new BigDecimal("500.0"),
            LocalDate.of(2026, 7, 8),
            null,
            PantryItemSource.MANUAL);
    StoredPantryItem updated = repository.upsert(USER_A, manualWhey, T2);
    assertThat(updated.id()).isEqualTo(inserted.id());
    assertThat(updated.item()).isEqualTo(manualWhey);
    assertThat(updated.item().consumptionSource()).isNull();

    // Borrar solo afecta al propietario.
    assertThat(repository.deleteByOwnerAndFood(USER_A, "fresh-cheese")).isFalse();
    assertThat(repository.deleteByOwnerAndFood(USER_A, "whey-protein")).isTrue();
    assertThat(repository.findByOwnerAndFood(USER_A, "whey-protein")).isEmpty();
    assertThat(repository.findByOwnerAndFood(userB, "fresh-cheese")).isPresent();
  }
}
