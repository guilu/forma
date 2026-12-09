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
 * Verifies V76 (issue #307): {@code food_catalog.shelf_life_days}/{@code non_perishable} seeded
 * only for active plan foods, {@code pantry_item} constraints, and {@code
 * shopping_list_items.food_id}/{@code pantry_deducted_grams}.
 *
 * <p>Uses its own in-memory H2 instance so it never interferes with the shared Spring test DB.
 */
class PantryAndShelfLifeMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v76_pantry_shelf_life_migration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

  private static Connection connection;

  @BeforeAll
  static void migrateThroughV76WithCustomCatalogFood() throws Exception {
    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .target("75")
        .load()
        .migrate();

    connection = DriverManager.getConnection(JDBC_URL, "sa", "");
    try (Statement st = connection.createStatement()) {
      // Un alimento fuera del plan activo debe quedar sin configurar (conservador: no arrastra).
      st.execute(
          "INSERT INTO food_catalog (id, name, kcal, protein_g, carbs_g, fat_g)"
              + " VALUES ('extra-catalog-food', 'Alimento fuera del plan', 100, 5.0, 10.0, 2.0)");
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
  void seedsOnlyActivePlanFoodsAndLeavesOtherCatalogFoodsUnknown() throws Exception {
    assertShelfLife("whey-protein", true, null);
    assertShelfLife("rice", true, null);
    assertShelfLife("olive-oil", true, null);
    assertShelfLife("oats", true, null);
    assertShelfLife("chicken", false, 3);
    assertShelfLife("salad", false, 5);
    assertShelfLife("fish", false, 2);
    assertShelfLife("eggs", false, 21);
    assertShelfLife("potato", false, 21);

    // El alimento que no está en el plan activo queda sin caducidad definida.
    assertShelfLife("extra-catalog-food", false, null);
  }

  @Test
  void rejectsInvalidFoodShelfLifeCombinations() {
    assertSqlError("UPDATE food_catalog SET shelf_life_days = 0 WHERE id = 'extra-catalog-food'");
    assertSqlError(
        "UPDATE food_catalog SET non_perishable = TRUE, shelf_life_days = 5"
            + " WHERE id = 'extra-catalog-food'");
  }

  @Test
  void enforcesPantryItemConstraints() throws Exception {
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
              + " VALUES ('11111111-1111-4111-8111-111111111111',"
              + " '00000000-0000-0000-0000-000000000000', 'whey-protein', 810.0,"
              + " DATE '2026-07-06', NULL, 'AUTO')");
    }

    // Duplicado (user_id, food_id)
    assertSqlError(
        "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
            + " VALUES ('22222222-2222-4222-8222-222222222222',"
            + " '00000000-0000-0000-0000-000000000000', 'whey-protein', 200.0,"
            + " DATE '2026-07-06', NULL, 'MANUAL')");

    // Gramos <= 0
    assertSqlError(
        "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
            + " VALUES ('33333333-3333-4333-8333-333333333333',"
            + " '00000000-0000-0000-0000-000000000000', 'rice', 0.0,"
            + " DATE '2026-07-06', NULL, 'MANUAL')");

    // Caducidad anterior a la fecha de entrada
    assertSqlError(
        "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
            + " VALUES ('44444444-4444-4444-8444-444444444444',"
            + " '00000000-0000-0000-0000-000000000000', 'salad', 100.0,"
            + " DATE '2026-07-06', DATE '2026-07-05', 'AUTO')");

    // Origen desconocido
    assertSqlError(
        "INSERT INTO pantry_item (id, user_id, food_id, grams, added_on, expires_on, source)"
            + " VALUES ('55555555-5555-4555-8555-555555555555',"
            + " '00000000-0000-0000-0000-000000000000', 'oats', 100.0,"
            + " DATE '2026-07-06', NULL, 'UNKNOWN')");
  }

  private static void assertShelfLife(
      String foodId, boolean expectedNonPerishable, Integer expectedDays) throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT non_perishable, shelf_life_days FROM food_catalog WHERE id = ?")) {
      ps.setString(1, foodId);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getBoolean(1)).isEqualTo(expectedNonPerishable);
        int days = rs.getInt(2);
        Integer actualDays = rs.wasNull() ? null : days;
        assertThat(actualDays).isEqualTo(expectedDays);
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
