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
 * Verifies V80 (issue #325): {@code pantry_item.consumption_source} backfills existing {@code AUTO}
 * rows to {@code PLAN}, leaves {@code MANUAL} rows {@code NULL}, and enforces valid values and
 * manual exclusivity.
 *
 * <p>Uses its own in-memory H2 instance so it never interferes with the shared Spring test DB.
 */
class PantryConsumptionSourceMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v80_pantry_consumption_source_migration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String USER_ID = "00000000-0000-0000-0000-000000000000";

  private static Connection connection;

  @BeforeAll
  static void migrateThroughV80WithPreExistingPantryRows() throws Exception {
    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .target("79")
        .load()
        .migrate();

    connection = DriverManager.getConnection(JDBC_URL, "sa", "");
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
              + " VALUES ('11111111-1111-4111-8111-111111111111', '"
              + USER_ID
              + "', 'whey-protein', 810.0, DATE '2026-07-06', NULL, 'AUTO')");
      st.execute(
          "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
              + " VALUES ('22222222-2222-4222-8222-222222222222', '"
              + USER_ID
              + "', 'oats', 500.0, DATE '2026-07-06', NULL, 'MANUAL')");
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
  void backfillsAutoRowsToPlanAndLeavesManualRowsNull() throws Exception {
    assertConsumptionSource("whey-protein", "PLAN");
    assertConsumptionSource("oats", null);
  }

  @Test
  void acceptsValidAutoValuesAndRejectsUnknownOrManualWithSource() throws Exception {
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO pantry_item"
              + " (id, user_id, food_id, grams, added_on, expires_on, source, consumption_source)"
              + " VALUES ('33333333-3333-4333-8333-333333333333', '"
              + USER_ID
              + "', 'rice', 400.0, DATE '2026-07-06', NULL, 'AUTO', 'DIARY')");
      st.execute(
          "INSERT INTO pantry_item"
              + " (id, user_id, food_id, grams, added_on, expires_on, source, consumption_source)"
              + " VALUES ('44444444-4444-4444-8444-444444444444', '"
              + USER_ID
              + "', 'tuna', 200.0, DATE '2026-07-06', NULL, 'AUTO', 'MIXED')");
    }
    assertConsumptionSource("rice", "DIARY");
    assertConsumptionSource("tuna", "MIXED");

    assertSqlError("UPDATE pantry_item SET consumption_source = 'UNKNOWN' WHERE food_id = 'rice'");
    assertSqlError("UPDATE pantry_item SET consumption_source = 'DIARY' WHERE food_id = 'oats'");
  }

  private static void assertConsumptionSource(String foodId, String expected) throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT consumption_source FROM pantry_item WHERE food_id = ?")) {
      ps.setString(1, foodId);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo(expected);
      }
    }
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
