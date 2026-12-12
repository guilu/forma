package dev.diegobarrioh.forma;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;

/**
 * Escenario de V81 (issue #338) compartido por la prueba en H2 y la de PostgreSQL real: migra hasta
 * V80, siembra el caso del plátano duplicado y migra el resto.
 *
 * <p>Datos, equivalentes a los de producción del issue y con algún caso límite más:
 *
 * <ul>
 *   <li>{@code mercadona-banana}: el importado de la semilla ({@code external_id = 3819}), con la
 *       url completa de la tienda y su precio sincronizado.
 *   <li>{@code mercadona-3819}: tecleado a mano, misma tienda y misma url, sin {@code external_id}.
 *   <li>{@code mercadona-platano-a-mano}: tecleado a mano con la url corta {@code /product/3819};
 *       no comparte url, pero el id de tienda que se deduce de ella es el del importado.
 *   <li>{@code mercadona-a-mano-unico}: tecleado a mano y sin pareja; no se toca.
 *   <li>Usuario A: una fila de {@code shopping_products} para el importado y otra para el duplicado
 *       (con notas y alimento enlazado), y una lista con un artículo por cada forma de referencia.
 *   <li>Usuario B: solo filas para los dos duplicados, ninguna para el importado.
 * </ul>
 */
final class DuplicateStoreProductsMigrationScenario {

  static final String USER_A = "3380000a-0000-4000-8000-000000000001";
  static final String USER_B = "3380000b-0000-4000-8000-000000000002";
  static final String A_KEPT_ROW = "338000a1-0000-4000-8000-000000000001";
  static final String A_DUPLICATE_ROW = "338000a2-0000-4000-8000-000000000002";
  static final String B_FIRST_ROW = "338000b1-0000-4000-8000-000000000001";
  static final String B_SECOND_ROW = "338000b2-0000-4000-8000-000000000002";
  static final String LIST = "338000c0-0000-4000-8000-000000000000";
  static final String ITEM_VIA_OWN_ROW = "338000c1-0000-4000-8000-000000000001";
  static final String ITEM_VIA_CATALOG_ID = "338000c2-0000-4000-8000-000000000002";
  static final String ITEM_UNRELATED = "338000c3-0000-4000-8000-000000000003";

  private static final String URL = "https://tienda.mercadona.es/product/3819/platano-canarias-igp";

  private DuplicateStoreProductsMigrationScenario() {}

  /** Migra hasta V80, siembra el escenario y aplica el resto de migraciones. */
  static void migrateWithDuplicates(FluentConfiguration flyway, Connection conn)
      throws SQLException {
    Flyway before = flyway.target("80").load();
    before.migrate();
    seed(conn);
    flyway.target("latest").load().migrate();
  }

  private static void seed(Connection conn) throws SQLException {
    update(
        conn,
        "UPDATE store_product SET url = ?, price_eur = 0.44, package_amount = 0.15,"
            + " package_unit = 'KG', food_id = NULL, notes = NULL WHERE id = 'mercadona-banana'",
        URL);
    insertHandTypedProduct(conn, "mercadona-3819", URL, "banana", "0.39", "Pieza de 170 g");
    insertHandTypedProduct(
        conn,
        "mercadona-platano-a-mano",
        "https://tienda.mercadona.es/product/3819",
        "banana",
        "0.41",
        null);
    insertHandTypedProduct(
        conn,
        "mercadona-a-mano-unico",
        "https://tienda.mercadona.es/product/999999",
        null,
        "1.00",
        null);

    insertUser(conn, USER_A, "v81-a@forma.local");
    insertUser(conn, USER_B, "v81-b@forma.local");
    insertShoppingProduct(conn, A_KEPT_ROW, USER_A, "mercadona-banana", null, null);
    insertShoppingProduct(conn, A_DUPLICATE_ROW, USER_A, "mercadona-3819", "banana", "Maduros");
    insertShoppingProduct(conn, B_FIRST_ROW, USER_B, "mercadona-3819", null, "Sueltos");
    insertShoppingProduct(conn, B_SECOND_ROW, USER_B, "mercadona-platano-a-mano", "banana", "IGP");

    update(
        conn,
        "INSERT INTO shopping_lists (id, user_id, week_start_date, status, source)"
            + " VALUES (CAST(? AS UUID), CAST(? AS UUID), DATE '2026-12-07', 'ACTIVE', 'PLAN')",
        LIST,
        USER_A);
    insertItem(conn, ITEM_VIA_OWN_ROW, A_DUPLICATE_ROW);
    insertItem(conn, ITEM_VIA_CATALOG_ID, "mercadona-3819");
    insertItem(conn, ITEM_UNRELATED, "mercadona-a-mano-unico");
  }

  /** Comprueba el resultado de V81 sobre el escenario sembrado. */
  static void assertMerged(Connection conn) throws SQLException {
    assertThat(
            column(
                conn,
                "SELECT id FROM store_product WHERE id IN (?, ?, ?, ?) ORDER BY id",
                "mercadona-3819",
                "mercadona-platano-a-mano",
                "mercadona-banana",
                "mercadona-a-mano-unico"))
        .containsExactly("mercadona-a-mano-unico", "mercadona-banana");

    // Solo queda el importado para el plátano, con su precio sincronizado; hereda el alimento.
    assertThat(
            column(
                conn,
                "SELECT id FROM store_product WHERE food_id = 'banana' AND available ORDER BY id"))
        .containsExactly("mercadona-banana");
    assertThat(
            column(conn, "SELECT price_eur FROM store_product WHERE id = 'mercadona-banana'")
                .stream()
                .map(BigDecimal::new)
                .toList())
        .singleElement()
        .satisfies(price -> assertThat(price).isEqualByComparingTo("0.44"));
    assertThat(column(conn, "SELECT notes FROM store_product WHERE id = 'mercadona-banana'"))
        .containsExactly("Pieza de 170 g");

    // Usuario A: queda su fila del importado, con lo que aportaba la del duplicado.
    assertThat(rowsOf(conn, USER_A))
        .containsExactly(A_KEPT_ROW + "|mercadona-banana|banana|Maduros");
    // Usuario B: la de menor id sobrevive y se repunta; las notas de ambas se conservan.
    assertThat(rowsOf(conn, USER_B))
        .containsExactly(B_FIRST_ROW + "|mercadona-banana|banana|Sueltos\nIGP");

    assertThat(
            column(
                conn,
                "SELECT product_id FROM shopping_list_items WHERE id = CAST(? AS UUID)",
                ITEM_VIA_OWN_ROW))
        .containsExactly(A_KEPT_ROW);
    assertThat(
            column(
                conn,
                "SELECT product_id FROM shopping_list_items WHERE id = CAST(? AS UUID)",
                ITEM_VIA_CATALOG_ID))
        .containsExactly("mercadona-banana");
    assertThat(
            column(
                conn,
                "SELECT product_id FROM shopping_list_items WHERE id = CAST(? AS UUID)",
                ITEM_UNRELATED))
        .containsExactly("mercadona-a-mano-unico");
  }

  private static List<String> rowsOf(Connection conn, String userId) throws SQLException {
    return column(
        conn,
        "SELECT CAST(id AS VARCHAR(36)) || '|' || store_product_id || '|'"
            + " || COALESCE(linked_food_item_id, '') || '|' || COALESCE(notes, '')"
            + " FROM shopping_products WHERE user_id = CAST(? AS UUID) ORDER BY id",
        userId);
  }

  private static void insertHandTypedProduct(
      Connection conn, String id, String url, String food, String price, String notes)
      throws SQLException {
    update(
        conn,
        "INSERT INTO store_product (id, store, name, food_id, price_eur, url, category, notes,"
            + " package_amount, package_unit)"
            + " VALUES (?, 'MERCADONA', 'Plátano de Canarias IGP', ?, CAST(? AS NUMERIC),"
            + " ?, 'FRUTAS_Y_VERDURAS', ?, 0.17, 'KG')",
        id,
        food,
        price,
        url,
        notes);
  }

  private static void insertUser(Connection conn, String id, String email) throws SQLException {
    update(
        conn,
        "INSERT INTO users (id, email, password_hash) VALUES (CAST(? AS UUID), ?, '!')",
        id,
        email);
  }

  private static void insertShoppingProduct(
      Connection conn, String id, String userId, String storeProductId, String food, String notes)
      throws SQLException {
    update(
        conn,
        "INSERT INTO shopping_products (id, user_id, store_product_id, linked_food_item_id, notes)"
            + " VALUES (CAST(? AS UUID), CAST(? AS UUID), ?, ?, ?)",
        id,
        userId,
        storeProductId,
        food,
        notes);
  }

  private static void insertItem(Connection conn, String id, String productId) throws SQLException {
    update(
        conn,
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit)"
            + " VALUES (CAST(? AS UUID), CAST(? AS UUID), ?, 3, 1.17, FALSE, 'UD')",
        id,
        LIST,
        productId);
  }

  private static void update(Connection conn, String sql, String... args) throws SQLException {
    try (PreparedStatement ps = conn.prepareStatement(sql)) {
      bind(ps, args);
      ps.executeUpdate();
    }
  }

  private static List<String> column(Connection conn, String sql, String... args)
      throws SQLException {
    try (PreparedStatement ps = conn.prepareStatement(sql)) {
      bind(ps, args);
      try (ResultSet rs = ps.executeQuery()) {
        List<String> values = new ArrayList<>();
        while (rs.next()) {
          values.add(rs.getString(1));
        }
        return values;
      }
    }
  }

  private static void bind(PreparedStatement ps, String... args) throws SQLException {
    for (int i = 0; i < args.length; i++) {
      ps.setString(i + 1, args[i]);
    }
  }
}
