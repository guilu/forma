package dev.diegobarrioh.forma.delivery.store;

import static dev.diegobarrioh.forma.support.AuthTestSupport.asAdmin;
import static dev.diegobarrioh.forma.support.AuthTestSupport.asUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.diegobarrioh.forma.adapter.mercadona.MercadonaHttpTransport;
import dev.diegobarrioh.forma.adapter.mercadona.MercadonaProductNotFoundException;
import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End-to-end tests for admin bulk store-price refresh ({@code POST/GET
 * /api/v1/store-products/refresh}, issue #330): authorization, summary reporting and concurrent
 * execution protection.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:forma_store_bulk_refresh;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "forma.store-prices.refresh.delay-ms=0"
    })
class StoreProductBulkRefreshControllerTest {

  private static final String REFRESH_PATH = "/api/v1/store-products/refresh";
  private static final String PRODUCT_URL = "https://tienda.mercadona.es/api/products/";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @MockBean private MercadonaHttpTransport transport;

  @BeforeEach
  void defaultTransportError() {
    doThrow(new StoreCatalogUnavailableException("Error de red simulado"))
        .when(transport)
        .get(anyString());
  }

  @Test
  void ordinaryUserCannotTriggerOrInspectBulkRefresh() throws Exception {
    UUID userId = UUID.randomUUID();
    mockMvc
        .perform(post(REFRESH_PATH).with(asUser(userId, "user@forma.test")).with(csrf()))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(get(REFRESH_PATH).with(asUser(userId, "user@forma.test")))
        .andExpect(status().isForbidden());
  }

  @Test
  void adminStartsBulkRefreshBlocksConcurrentRunAndReadsFinalSummary() throws Exception {
    UUID adminId = UUID.randomUUID();
    CountDownLatch firstCallReached = new CountDownLatch(1);
    CountDownLatch releaseFirstCall = new CountDownLatch(1);

    doAnswer(
            invocation -> {
              firstCallReached.countDown();
              assertThat(releaseFirstCall.await(5, TimeUnit.SECONDS)).isTrue();
              return mercadonaProductJson("86341", "Copos de avena Brüggen", "1.65");
            })
        .when(transport)
        .get(PRODUCT_URL + "86341/");

    doThrow(new MercadonaProductNotFoundException("404"))
        .when(transport)
        .get(PRODUCT_URL + "18018/");

    doReturn(mercadonaProductJson("5044", "Arroz redondo Hacendado", "1.20"))
        .when(transport)
        .get(PRODUCT_URL + "5044/");

    try {
      mockMvc
          .perform(post(REFRESH_PATH).with(asAdmin(adminId, "admin@forma.test")).with(csrf()))
          .andExpect(status().isAccepted())
          .andExpect(jsonPath("$.status").value("RUNNING"));

      assertThat(firstCallReached.await(5, TimeUnit.SECONDS)).isTrue();

      // A second request while the first batch is still active is rejected with 409 Conflict.
      mockMvc
          .perform(post(REFRESH_PATH).with(asAdmin(adminId, "admin@forma.test")).with(csrf()))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("CONFLICT"));
    } finally {
      releaseFirstCall.countDown();
    }

    JsonNode completed = awaitCompleted(adminId);
    assertThat(completed.get("status").asText()).isEqualTo("COMPLETED");
    assertThat(completed.get("candidates").asInt()).isGreaterThanOrEqualTo(3);
    assertThat(completed.get("refreshed").asInt()).isEqualTo(2);
    assertThat(completed.get("unavailable").asInt()).isGreaterThanOrEqualTo(1);
    assertThat(completed.get("failed").asInt()).isGreaterThanOrEqualTo(1);
  }

  private JsonNode awaitCompleted(UUID adminId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      String body =
          mockMvc
              .perform(get(REFRESH_PATH).with(asAdmin(adminId, "admin@forma.test")))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      JsonNode json = objectMapper.readTree(body);
      if ("COMPLETED".equals(json.get("status").asText())) {
        return json;
      }
      Thread.sleep(25);
    }
    throw new AssertionError("Bulk refresh did not complete within 10 seconds");
  }

  private static String mercadonaProductJson(String id, String name, String price) {
    return """
        {
          "id": "%s",
          "display_name": "%s",
          "packaging": "Paquete",
          "published": true,
          "share_url": "https://tienda.mercadona.es/product/%s",
          "price_instructions": {
            "unit_price": "%s",
            "unit_size": 1.0,
            "size_format": "kg"
          }
        }
        """
        .formatted(id, name, id, price);
  }
}
