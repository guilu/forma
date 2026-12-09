package dev.diegobarrioh.forma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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
 * Verifies V75 (issue #306): {@code food_catalog.unit_weight_grams} with eggs seeded at 60 g,
 * backfill of imported Mercadona products whose {@code package_size} already states the size,
 * uppercase normalisation of {@code package_unit}, and {@code
 * shopping_list_items.quantity_calculated}.
 *
 * <p>Uses its own in-memory H2 instance so it never interferes with the shared Spring test DB.
 */
class UnitWeightAndPackageBackfillMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v75_unit_weight_migration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

  private static Connection connection;

  @BeforeAll
  static void migrateThroughV75WithSimulatedPreV75ImportedRows() throws Exception {
    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .target("74")
        .load()
        .migrate();

    connection = DriverManager.getConnection(JDBC_URL, "sa", "");
    try (Statement st = connection.createStatement()) {
      st.execute(
          "INSERT INTO store_product (id, store, name, food_id, package_size, category)"
              + " VALUES"
              + " ('mercadona-4740', 'MERCADONA', 'Aceite de oliva virgen extra', 'olive-oil',"
              + "  'Botella 1 l', 'GRASAS_Y_ACEITES'),"
              + " ('mercadona-34865', 'MERCADONA', 'Almendra natural', 'almonds-walnuts',"
              + "  'Paquete 0.2 kg', 'GRASAS_Y_ACEITES'),"
              + " ('mercadona-69239', 'MERCADONA', 'Batata', 'sweet-potato',"
              + "  'Pieza 0.45 kg', 'CEREALES_Y_LEGUMBRES'),"
              + " ('mercadona-3819', 'MERCADONA', 'Plátano de Canarias', 'banana',"
              + "  'Pieza 0.17 kg', 'FRUTAS_Y_VERDURAS'),"
              + " ('mercadona-lower', 'MERCADONA', 'Refrescado previo', 'oats',"
              + "  'Caja 0.8 kg', 'CEREALES_Y_LEGUMBRES')");
      st.execute(
          "UPDATE store_product SET package_amount = 0.8, package_unit = 'kg'"
              + " WHERE id = 'mercadona-lower'");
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
  void seedsEggUnitWeightAndLeavesOtherFoodsNull() throws Exception {
    assertThat(unitWeightOf("eggs")).isEqualByComparingTo("60.0");
    assertThat(unitWeightOf("oats")).isNull();
    assertThat(unitWeightOf("sweet-potato")).isNull();
  }

  @Test
  void rejectsZeroOrNegativeUnitWeightGrams() {
    assertThatThrownBy(
            () -> {
              try (Statement st = connection.createStatement()) {
                st.execute("UPDATE food_catalog SET unit_weight_grams = 0 WHERE id = 'oats'");
              }
            })
        .isInstanceOf(SQLException.class);
  }

  @Test
  void backfillsKnownImportedMercadonaProductsAndNormalisesLowercaseUnits() throws Exception {
    assertPackage("mercadona-4740", "1", "L");
    assertPackage("mercadona-34865", "0.2", "KG");
    assertPackage("mercadona-69239", "0.45", "KG");
    assertPackage("mercadona-3819", "0.17", "KG");
    assertPackage("mercadona-lower", "0.8", "KG");
    // Unmatched seeded row without declared size stays null — nothing invented.
    assertPackageIsNull("mercadona-sweet-potato");
  }

  private static BigDecimal unitWeightOf(String foodId) throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement("SELECT unit_weight_grams FROM food_catalog WHERE id = ?")) {
      ps.setString(1, foodId);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        return rs.getBigDecimal(1);
      }
    }
  }

  private static void assertPackage(String productId, String expectedAmount, String expectedUnit)
      throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT package_amount, package_unit FROM store_product WHERE id = ?")) {
      ps.setString(1, productId);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getBigDecimal(1)).isEqualByComparingTo(expectedAmount);
        assertThat(rs.getString(2)).isEqualTo(expectedUnit);
      }
    }
  }

  private static void assertPackageIsNull(String productId) throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT package_amount, package_unit FROM store_product WHERE id = ?")) {
      ps.setString(1, productId);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getBigDecimal(1)).isNull();
        assertThat(rs.getString(2)).isNull();
      }
    }
  }
}
