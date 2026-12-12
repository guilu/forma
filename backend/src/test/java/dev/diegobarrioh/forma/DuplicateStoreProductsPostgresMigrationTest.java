package dev.diegobarrioh.forma;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * V81 (issue #338) contra PostgreSQL 17 real, con los mismos datos que {@link
 * DuplicateStoreProductsMigrationTest}.
 *
 * <p>Usa la misma base que {@link RealPostgresMigrationTest} (las variables {@code
 * SPRING_DATASOURCE_*} del job {@code postgres-migrations}), pero en un esquema propio que crea
 * vacío y borra al terminar: necesita migrar solo hasta V80, sembrar y migrar el resto, y el
 * esquema público ya está migrado entero por el contexto de Spring.
 */
@Tag("postgres")
class DuplicateStoreProductsPostgresMigrationTest {

  private static final String SCHEMA = "v81_duplicate_store_products";

  @Test
  void mergesHandTypedDuplicatesIntoTheImportedProduct() throws Exception {
    String url = env("SPRING_DATASOURCE_URL", "jdbc:postgresql://localhost:5432/forma");
    String user = env("SPRING_DATASOURCE_USERNAME", "forma");
    String password = env("SPRING_DATASOURCE_PASSWORD", "forma_local_password");
    String schemaUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;

    try (Connection conn = DriverManager.getConnection(schemaUrl, user, password)) {
      dropSchema(conn);
      try {
        DuplicateStoreProductsMigrationScenario.migrateWithDuplicates(
            Flyway.configure()
                .dataSource(schemaUrl, user, password)
                .schemas(SCHEMA)
                .locations("classpath:db/migration"),
            conn);
        DuplicateStoreProductsMigrationScenario.assertMerged(conn);
      } finally {
        dropSchema(conn);
      }
    }
  }

  private static void dropSchema(Connection conn) throws Exception {
    try (Statement st = conn.createStatement()) {
      st.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }
  }

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value;
  }
}
