package dev.diegobarrioh.forma;

import java.sql.Connection;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * V81 (issue #338) en H2: funde los productos de tienda tecleados a mano en el importado que
 * comparte tienda y url. Base propia, para no tocar la H2 compartida de los tests de Spring.
 *
 * <p>La misma comprobación contra PostgreSQL 17 real está en {@link
 * DuplicateStoreProductsPostgresMigrationTest}.
 */
class DuplicateStoreProductsMigrationTest {

  private static final String JDBC_URL =
      "jdbc:h2:mem:v81_duplicate_store_products;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

  @Test
  void mergesHandTypedDuplicatesIntoTheImportedProduct() throws Exception {
    try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "")) {
      DuplicateStoreProductsMigrationScenario.migrateWithDuplicates(
          Flyway.configure().dataSource(JDBC_URL, "sa", "").locations("classpath:db/migration"),
          conn);
      DuplicateStoreProductsMigrationScenario.assertMerged(conn);
    }
  }
}
