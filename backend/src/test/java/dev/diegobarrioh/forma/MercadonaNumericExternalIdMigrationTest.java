package dev.diegobarrioh.forma;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * Verifies V77 backfills {@code external_id} from {@code mercadona-<number>} ids when safe and
 * leaves colliding duplicates and non-numeric rows untouched (issue #330).
 */
class MercadonaNumericExternalIdMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v77_mercadona_external_id;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

  @Test
  void backfillsNumericMercadonaIdsWithoutTouchingDuplicatesOrManualRows() throws Exception {
    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .target("76")
        .load()
        .migrate();

    try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "");
        Statement st = conn.createStatement()) {
      // Mirror production state: olive oil was replaced by manual row `mercadona-4740`, almonds
      // has an extra manual row `mercadona-34865`, and `mercadona-3819` duplicates
      // `mercadona-banana` (which already holds external_id = '3819').
      st.execute("DELETE FROM store_product WHERE id = 'mercadona-olive-oil'");
      st.execute(
          """
          INSERT INTO store_product (id, store, name, food_id, price_eur, category, external_id)
          VALUES
            ('mercadona-4740', 'MERCADONA', 'Aceite de oliva virgen extra Hacendado',
             'olive-oil', 4.80, 'GRASAS_Y_ACEITES', NULL),
            ('mercadona-34865', 'MERCADONA', 'Almendra natural Hacendado',
             'almonds-walnuts', 2.30, 'GRASAS_Y_ACEITES', NULL),
            ('mercadona-3819', 'MERCADONA', 'Plátano de Canarias IGP',
             'banana', 0.39, 'FRUTAS_Y_VERDURAS', NULL),
            ('mercadona-manual-1', 'MERCADONA', 'Producto manual con sufijo no numérico',
             NULL, 1.00, 'OTROS', NULL)
          """);
    }

    Flyway.configure()
        .dataSource(JDBC_URL, "sa", "")
        .locations("classpath:db/migration")
        .load()
        .migrate();

    try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "")) {
      assertThat(externalIdOf(conn, "mercadona-4740")).isEqualTo("4740");
      assertThat(externalIdOf(conn, "mercadona-34865")).isEqualTo("34865");
      // Collides with mercadona-banana's external_id = '3819': must remain NULL.
      assertThat(externalIdOf(conn, "mercadona-3819")).isNull();
      assertThat(externalIdOf(conn, "mercadona-banana")).isEqualTo("3819");
      // Non-numeric ids stay NULL.
      assertThat(externalIdOf(conn, "mercadona-manual-1")).isNull();
      assertThat(externalIdOf(conn, "mercadona-whey-protein")).isNull();
    }
  }

  private static String externalIdOf(Connection conn, String id) throws Exception {
    try (PreparedStatement ps =
        conn.prepareStatement("SELECT external_id FROM store_product WHERE id = ?")) {
      ps.setString(1, id);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).as("row %s should exist", id).isTrue();
        return rs.getString(1);
      }
    }
  }
}
