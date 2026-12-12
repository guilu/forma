package dev.diegobarrioh.forma.delivery.shopping;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.diegobarrioh.forma.application.AddManualShoppingItem;
import dev.diegobarrioh.forma.application.NotFoundException;
import dev.diegobarrioh.forma.application.ShoppingListService;
import dev.diegobarrioh.forma.application.ShoppingListView;
import dev.diegobarrioh.forma.application.StoredShoppingListItem;
import dev.diegobarrioh.forma.application.ValidationException;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.ShoppingBudget;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemOrigin;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import dev.diegobarrioh.forma.support.WebMvcAuthTestConfig;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Web-slice tests for {@link ShoppingListController} (FOR-39, FOR-108, FOR-109): the list + budget
 * response including {@code unit}/{@code servings}/{@code generatedAt}/{@code productUrl}, the
 * check-toggle, the regenerate command, the quantity-edit command, and not-found/validation
 * handling.
 */
@WebMvcTest(ShoppingListController.class)
@Import(WebMvcAuthTestConfig.class)
class ShoppingListControllerTest {

  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T08:00:00Z");
  private static final Instant PRICE_SYNCED_AT = Instant.parse("2026-06-24T04:15:00Z");
  private static final UUID PLAN_ID = UUID.fromString("00000000-0000-4000-8000-0000000000a1");

  @Autowired private MockMvc mockMvc;
  @MockBean private ShoppingListService service;

  private static ShoppingListView view() {
    return new ShoppingListView(
        LocalDate.of(2026, 7, 6),
        ShoppingListStatus.ACTIVE,
        List.of(
            new ShoppingListView.Entry(
                "i1",
                "p1",
                "Avena",
                ShoppingCategory.CEREALES_Y_LEGUMBRES,
                2,
                true,
                new BigDecimal("3.90"),
                false,
                ShoppingUnit.KG,
                4,
                "https://tienda.mercadona.es/p1",
                "1 kg",
                new BigDecimal("1.95"),
                null,
                new BigDecimal("680.0"),
                List.of(
                    new ShoppingListItemUse(
                        DayOfWeek.MONDAY,
                        MealType.BREAKFAST,
                        "Desayuno",
                        null,
                        new BigDecimal("80.0")),
                    new ShoppingListItemUse(
                        DayOfWeek.WEDNESDAY,
                        MealType.BREAKFAST,
                        "Desayuno",
                        "Bol de avena y proteína",
                        new BigDecimal("600.0"))),
                true,
                "oats",
                new BigDecimal("200.0"),
                false,
                PRICE_SYNCED_AT,
                12,
                true,
                false)),
        new ShoppingBudget(
            new BigDecimal("24.60"),
            new BigDecimal("106.52"),
            new BigDecimal("120.00"),
            false,
            new BigDecimal("19.80"),
            1),
        GENERATED_AT,
        ShoppingListSource.PLAN,
        PLAN_ID,
        "Plan recomposición",
        false,
        List.of(
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.LUNCH,
                "Comida",
                ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                "Comida libre controlada: una proteína, un carbohidrato y una verdura.")));
  }

  @Test
  void returnsListWithItemsAndBudget() throws Exception {
    when(service.currentView()).thenReturn(view());

    mockMvc
        .perform(get("/api/v1/shopping/list"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.generatedAt").value(GENERATED_AT.toString()))
        .andExpect(jsonPath("$.source").value("PLAN"))
        .andExpect(jsonPath("$.sourcePlanId").value(PLAN_ID.toString()))
        .andExpect(jsonPath("$.sourcePlanName").value("Plan recomposición"))
        .andExpect(jsonPath("$.stale").value(false))
        .andExpect(jsonPath("$.items[0].id").value("i1"))
        .andExpect(jsonPath("$.items[0].productId").value("p1"))
        .andExpect(jsonPath("$.items[0].productName").value("Avena"))
        .andExpect(jsonPath("$.items[0].category").value("CEREALES_Y_LEGUMBRES"))
        .andExpect(jsonPath("$.items[0].catalogued").value(true))
        .andExpect(jsonPath("$.items[0].unit").value("KG"))
        .andExpect(jsonPath("$.items[0].servings").value(4))
        .andExpect(jsonPath("$.items[0].productUrl").value("https://tienda.mercadona.es/p1"))
        .andExpect(jsonPath("$.items[0].requiredGrams").value(680.0))
        .andExpect(jsonPath("$.items[0].quantityCalculated").value(true))
        .andExpect(jsonPath("$.items[0].foodId").value("oats"))
        .andExpect(jsonPath("$.items[0].pantryDeductedGrams").value(200.0))
        .andExpect(jsonPath("$.items[0].coveredByPantry").value(false))
        .andExpect(jsonPath("$.items[0].priceSyncedAt").value(PRICE_SYNCED_AT.toString()))
        .andExpect(jsonPath("$.items[0].priceAgeDays").value(12))
        .andExpect(jsonPath("$.items[0].priceStale").value(true))
        .andExpect(jsonPath("$.items[0].productAvailable").value(false))
        .andExpect(jsonPath("$.items[0].origin").value("PLAN"))
        .andExpect(jsonPath("$.items[0].uses[0].dayOfWeek").value("MONDAY"))
        .andExpect(jsonPath("$.items[0].uses[0].mealType").value("BREAKFAST"))
        .andExpect(jsonPath("$.items[0].uses[0].mealName").value("Desayuno"))
        .andExpect(jsonPath("$.items[0].uses[0].dishName").value(nullValue()))
        .andExpect(jsonPath("$.items[0].uses[0].grams").value(80.0))
        .andExpect(jsonPath("$.items[0].uses[1].dayOfWeek").value("WEDNESDAY"))
        .andExpect(jsonPath("$.items[0].uses[1].dishName").value("Bol de avena y proteína"))
        .andExpect(jsonPath("$.items[0].uses[1].grams").value(600.0))
        .andExpect(jsonPath("$.uncovered[0].dayOfWeek").value("SUNDAY"))
        .andExpect(jsonPath("$.uncovered[0].mealType").value("LUNCH"))
        .andExpect(jsonPath("$.uncovered[0].mealName").value("Comida"))
        .andExpect(jsonPath("$.uncovered[0].reason").value("INSTRUCTIONS_ONLY"))
        .andExpect(
            jsonPath("$.uncovered[0].text")
                .value("Comida libre controlada: una proteína, un carbohidrato y una verdura."))
        .andExpect(jsonPath("$.uncovered[0].coveredManually").value(false))
        .andExpect(jsonPath("$.budget.weeklyEur").value(24.60))
        .andExpect(jsonPath("$.budget.monthlyEur").value(106.52))
        .andExpect(jsonPath("$.budget.weeklyThresholdEur").value(120.00))
        .andExpect(jsonPath("$.budget.overThreshold").value(false))
        .andExpect(jsonPath("$.budget.weeklyConsumptionEur").value(19.80))
        .andExpect(jsonPath("$.budget.consumptionOmittedItems").value(1));
  }

  @Test
  void exposesCatalogSourceAndStaleFlag() throws Exception {
    ShoppingListView staleCatalog =
        new ShoppingListView(
            LocalDate.of(2026, 7, 6),
            ShoppingListStatus.ACTIVE,
            List.of(),
            new ShoppingBudget(BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("120.00"), false),
            GENERATED_AT,
            ShoppingListSource.CATALOG,
            null,
            null,
            true);
    when(service.currentView()).thenReturn(staleCatalog);

    mockMvc
        .perform(get("/api/v1/shopping/list"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.source").value("CATALOG"))
        .andExpect(content().string(containsString("\"sourcePlanId\":null")))
        .andExpect(content().string(containsString("\"sourcePlanName\":null")))
        .andExpect(jsonPath("$.stale").value(true));
  }

  @Test
  void nullServingsAreReturnedAsNullNotOmitted() throws Exception {
    ShoppingListView viewWithNoServings =
        new ShoppingListView(
            LocalDate.of(2026, 7, 6),
            ShoppingListStatus.ACTIVE,
            List.of(
                new ShoppingListView.Entry(
                    "i1",
                    "p1",
                    "Bolsas",
                    ShoppingCategory.OTROS,
                    1,
                    true,
                    new BigDecimal("0.90"),
                    false,
                    ShoppingUnit.UD,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    List.of(),
                    false)),
            new ShoppingBudget(
                new BigDecimal("0.90"), new BigDecimal("3.90"), new BigDecimal("120.00"), false),
            GENERATED_AT);
    when(service.currentView()).thenReturn(viewWithNoServings);

    // Explicit-null check (not just "no value at path", which jsonPath cannot distinguish from
    // absence) — the spec requires servings: null / productUrl: null in the payload, never
    // omitted.
    mockMvc
        .perform(get("/api/v1/shopping/list"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].quantityCalculated").value(false))
        .andExpect(content().string(containsString("\"servings\":null")))
        .andExpect(content().string(containsString("\"productUrl\":null")))
        .andExpect(content().string(containsString("\"requiredGrams\":null")))
        .andExpect(content().string(containsString("\"uses\":[]")))
        .andExpect(content().string(containsString("\"uncovered\":[]")));
  }

  @Test
  void deletesItemFromActiveList() throws Exception {
    mockMvc
        .perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                "/api/v1/shopping/list/items/i1"))
        .andExpect(status().isNoContent());
  }

  @Test
  void togglesItemChecked() throws Exception {
    when(service.setChecked(eq("i1"), eq(true)))
        .thenReturn(
            new StoredShoppingListItem(
                "i1",
                new ShoppingListItem(
                    "p1", 2, new BigDecimal("3.90"), true, ShoppingUnit.UD, null)));

    mockMvc
        .perform(
            patch("/api/v1/shopping/list/items/i1/checked")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"checked\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("i1"))
        .andExpect(jsonPath("$.checked").value(true));
  }

  @Test
  void unknownItemReturnsNotFound() throws Exception {
    when(service.setChecked(eq("nope"), eq(true)))
        .thenThrow(new NotFoundException("No existe el artículo: nope"));

    mockMvc
        .perform(
            patch("/api/v1/shopping/list/items/nope/checked")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"checked\":true}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));
  }

  @Test
  void regenerateReturnsRebuiltListWithNewGeneratedAt() throws Exception {
    Instant newGeneratedAt = Instant.parse("2026-07-13T09:00:00Z");
    ShoppingListView regenerated =
        new ShoppingListView(
            LocalDate.of(2026, 7, 6),
            ShoppingListStatus.ACTIVE,
            List.of(
                new ShoppingListView.Entry(
                    "i2",
                    "p1",
                    "Avena",
                    ShoppingCategory.CEREALES_Y_LEGUMBRES,
                    1,
                    true,
                    new BigDecimal("1.95"),
                    false,
                    ShoppingUnit.UD,
                    null,
                    "https://tienda.mercadona.es/p1")),
            new ShoppingBudget(
                new BigDecimal("1.95"), new BigDecimal("8.44"), new BigDecimal("120.00"), false),
            newGeneratedAt);
    when(service.regenerate()).thenReturn(regenerated);

    mockMvc
        .perform(post("/api/v1/shopping/list/regenerate"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.generatedAt").value(newGeneratedAt.toString()))
        .andExpect(jsonPath("$.items[0].id").value("i2"))
        .andExpect(jsonPath("$.items[0].quantity").value(1))
        .andExpect(jsonPath("$.items[0].checked").value(false));
  }

  @Test
  void regenerateWithNoActiveListReturnsNotFound() throws Exception {
    when(service.regenerate()).thenThrow(new NotFoundException("No hay lista de compra activa"));

    mockMvc
        .perform(post("/api/v1/shopping/list/regenerate"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));
  }

  @Test
  void updatesItemQuantityAndRecalculatedCost() throws Exception {
    when(service.updateQuantity(eq("i1"), eq(5)))
        .thenReturn(
            new StoredShoppingListItem(
                "i1",
                new ShoppingListItem(
                    "p1", 5, new BigDecimal("9.75"), false, ShoppingUnit.KG, null)));

    mockMvc
        .perform(
            patch("/api/v1/shopping/list/items/i1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":5}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("i1"))
        .andExpect(jsonPath("$.quantity").value(5))
        .andExpect(jsonPath("$.estimatedCostEur").value(9.75))
        .andExpect(jsonPath("$.unit").value("KG"));
  }

  @Test
  void quantityEditOnUnknownItemReturnsNotFound() throws Exception {
    when(service.updateQuantity(eq("nope"), anyInt()))
        .thenThrow(new NotFoundException("No existe el artículo: nope"));

    mockMvc
        .perform(
            patch("/api/v1/shopping/list/items/nope")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":3}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));
  }

  @Test
  void rejectsQuantityLessThanOne() throws Exception {
    mockMvc
        .perform(
            patch("/api/v1/shopping/list/items/i1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":0}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void addsManualItemAndReturnsUpdatedListWithOriginAndCoveredFlag() throws Exception {
    ShoppingListView withManual =
        new ShoppingListView(
            LocalDate.of(2026, 7, 6),
            ShoppingListStatus.ACTIVE,
            List.of(
                new ShoppingListView.Entry(
                    "m1",
                    null,
                    "Fruta",
                    ShoppingCategory.OTROS,
                    7,
                    false,
                    null,
                    false,
                    ShoppingUnit.UD,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    List.of(),
                    true,
                    null,
                    BigDecimal.ZERO,
                    false,
                    null,
                    null,
                    false,
                    true,
                    ShoppingListItemOrigin.MANUAL)),
            new ShoppingBudget(BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("120.00"), false),
            GENERATED_AT,
            ShoppingListSource.PLAN,
            PLAN_ID,
            "Plan recomposición",
            false,
            List.of(
                new ShoppingListUncoveredItem(
                    DayOfWeek.MONDAY,
                    MealType.SNACK,
                    "Merienda",
                    ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                    "Con una pieza de fruta.",
                    true)));
    when(service.addManualItem(
            eq(
                new AddManualShoppingItem(
                    null, null, "Fruta", 7, ShoppingUnit.UD, "Con una pieza de fruta."))))
        .thenReturn(withManual);

    mockMvc
        .perform(
            post("/api/v1/shopping/list/items")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Fruta\",\"quantity\":7,\"uncoveredText\":\"Con una pieza de"
                        + " fruta.\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.items[0].id").value("m1"))
        .andExpect(jsonPath("$.items[0].productId").value(nullValue()))
        .andExpect(jsonPath("$.items[0].productName").value("Fruta"))
        .andExpect(jsonPath("$.items[0].origin").value("MANUAL"))
        .andExpect(jsonPath("$.items[0].quantity").value(7))
        .andExpect(jsonPath("$.uncovered[0].coveredManually").value(true));
  }

  @Test
  void rejectsManualItemWithInvalidPayloadOrMultipleSources() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/shopping/list/items")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Papel\",\"quantity\":0}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

    when(service.addManualItem(any()))
        .thenThrow(new ValidationException("Indica solo una opción."));
    mockMvc
        .perform(
            post("/api/v1/shopping/list/items")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"storeProductId\":\"sp1\",\"name\":\"Papel\",\"quantity\":1}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }
}
