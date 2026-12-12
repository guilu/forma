package dev.diegobarrioh.forma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Verifies V79 (issue #324): {@code shopping_list_items.origin}, nullable {@code product_id},
 * {@code custom_name}, {@code uncovered_text}, backfill to {@code PLAN} for pre-existing rows, and
 * CHECK constraints.
 *
 * <p>Uses its own in-memory H2 instance so it never interferes with the shared Spring test DB.
 */
class ShoppingListManualItemsMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v79_shopping_manual_items_migration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String LIST_ID = "11111111-2222-4333-8444-555555555555";
  private static final String PREEXISTING_ITEM_ID = "22222222-2222-4333-8444-555555555555";

  private static Connection connection;

  @BeforeAll
  static void migrateThroughV79WithPreexistingItem() throws Exception {
    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .target("78")
        .load()
        .migrate();

    connection = DriverManager.getConnection(JDBC_URL, "sa", "");
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO shopping_lists (id, user_id, week_start_date, status, source)"
              + " VALUES ('"
              + LIST_ID
              + "', '00000000-0000-0000-0000-000000000000', DATE '2026-07-06', 'ACTIVE', 'PLAN')");
      st.execute(
          "INSERT INTO shopping_list_items"
              + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit)"
              + " VALUES ('"
              + PREEXISTING_ITEM_ID
              + "', '"
              + LIST_ID
              + "', 'oats', 2, 3.90, FALSE, 'UD')");
    }

    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @AfterAll
  static void closeConnection() throws Exception {
    if (connection != null) {
      connection.close();
    }
  }

  @Test
  void backfillsPreexistingItemsToPlanWithNullCustomNameAndUncoveredText() throws Exception {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT origin, custom_name, uncovered_text FROM shopping_list_items WHERE id = ?")) {
      ps.setString(1, PREEXISTING_ITEM_ID);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("PLAN");
        assertThat(rs.getString(2)).isNull();
        assertThat(rs.getString(3)).isNull();
      }
    }
  }

  @Test
  void allowsFreeTextAndProductBackedManualItems() throws Exception {
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO shopping_list_items"
              + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit,"
              + " origin, custom_name, uncovered_text)"
              + " VALUES ('33333333-2222-4333-8444-555555555555', '"
              + LIST_ID
              + "', NULL, 7, NULL, FALSE, 'UD', 'MANUAL', 'Fruta',"
              + " 'Con una pieza de fruta. El Excel no dice cuál.')");
      st.execute(
          "INSERT INTO shopping_list_items"
              + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit,"
              + " origin, custom_name, uncovered_text)"
              + " VALUES ('44444444-2222-4333-8444-555555555555', '"
              + LIST_ID
              + "', 'mercadona-4740', 1, 4.80, FALSE, 'UD', 'MANUAL', NULL, NULL)");
    }
  }

  @Test
  void rejectsInvalidOriginIdentityAndQuantityCombinations() {
    // Origen desconocido
    assertSqlError(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, checked, unit, origin)"
            + " VALUES ('55555555-2222-4333-8444-555555555551', '"
            + LIST_ID
            + "', 'oats', 1, FALSE, 'UD', 'OTHER')");

    // PLAN sin product_id
    assertSqlError(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, checked, unit, origin, custom_name)"
            + " VALUES ('55555555-2222-4333-8444-555555555552', '"
            + LIST_ID
            + "', NULL, 1, FALSE, 'UD', 'PLAN', 'Algo')");

    // MANUAL sin product_id ni custom_name
    assertSqlError(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, checked, unit, origin, custom_name)"
            + " VALUES ('55555555-2222-4333-8444-555555555553', '"
            + LIST_ID
            + "', NULL, 1, FALSE, 'UD', 'MANUAL', '   ')");

    // MANUAL con ambos product_id y custom_name
    assertSqlError(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, checked, unit, origin, custom_name)"
            + " VALUES ('55555555-2222-4333-8444-555555555554', '"
            + LIST_ID
            + "', 'oats', 1, FALSE, 'UD', 'MANUAL', 'Avena')");

    // MANUAL con cantidad 0
    assertSqlError(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, checked, unit, origin, custom_name)"
            + " VALUES ('55555555-2222-4333-8444-555555555555', '"
            + LIST_ID
            + "', NULL, 0, FALSE, 'UD', 'MANUAL', 'Papel de cocina')");
  }

  private static void assertSqlError(String sql) {
    assertThatThrownBy(
            () -> {
              try (Statement st = connection.createStatement()) {
                st.execute(sql);
              }
            })
        .isInstanceOf(SQLException.class);
  }
}
