package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link PantryService} (issue #307): listing, manual upsert, expiry and delete. */
class PantryServiceTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-07-13T09:00:00Z"), ZoneOffset.UTC);

  private InMemoryPantryRepository pantryRepo;
  private PantryService service;

  @BeforeEach
  void setUp() {
    pantryRepo = new InMemoryPantryRepository();
    Map<String, CatalogFood> foods =
        Map.of(
            "whey-protein", food("whey-protein", "Whey proteína", null, true),
            "salad", food("salad", "Ensalada preparada", 5, false),
            "chicken", food("chicken", "Pechuga de pollo", 3, false),
            "yogurt", food("yogurt", "Yogur natural", 7, false),
            "cheese", food("cheese", "Queso fresco", 10, false),
            "mystery", food("mystery", "Alimento sin duración", null, false));
    FoodCatalogRepository foodRepo =
        new FoodCatalogRepository() {
          @Override
          public List<CatalogFood> findAll() {
            return List.copyOf(foods.values());
          }

          @Override
          public Optional<CatalogFood> findById(String id) {
            return Optional.ofNullable(foods.get(id));
          }

          @Override
          public void insert(CatalogFood food) {}

          @Override
          public void update(CatalogFood food) {}

          @Override
          public boolean delete(String id) {
            return false;
          }
        };
    service = new PantryService(pantryRepo, foodRepo, () -> USER_ID, CLOCK);
  }

  @Test
  void upsertsManualEntriesDerivingExpiryFromFoodShelfLife() {
    PantryItemView whey = service.upsertManual("whey-protein", new BigDecimal("750"), null);
    assertThat(whey.source()).isEqualTo(PantryItemSource.MANUAL);
    assertThat(whey.grams()).isEqualByComparingTo("750.0");
    assertThat(whey.addedOn()).isEqualTo(LocalDate.of(2026, 7, 13));
    assertThat(whey.expiresOn()).isNull();
    assertThat(whey.expired()).isFalse();
    assertThat(whey.expiringSoon()).isFalse();
    assertThat(whey.daysUntilExpiry()).isNull();
    assertThat(whey.nonPerishable()).isTrue();

    PantryItemView salad =
        service.upsertManual("salad", new BigDecimal("200"), LocalDate.of(2026, 7, 6));
    assertThat(salad.expiresOn()).isEqualTo(LocalDate.of(2026, 7, 11));
    assertThat(salad.expired()).isTrue();
    assertThat(salad.expiringSoon()).isFalse();
    assertThat(salad.daysUntilExpiry()).isEqualTo(-2);
    assertThat(salad.shelfLifeDays()).isEqualTo(5);

    PantryItemView mystery = service.upsertManual("mystery", new BigDecimal("300"), null);
    assertThat(mystery.expiresOn()).isNull();
    assertThat(mystery.expired()).isFalse();
    assertThat(mystery.expiringSoon()).isFalse();
    assertThat(mystery.daysUntilExpiry()).isNull();
    assertThat(mystery.nonPerishable()).isFalse();
    assertThat(mystery.shelfLifeDays()).isNull();

    assertThat(service.listCurrent())
        .extracting(PantryItemView::foodId)
        .containsExactly("mystery", "salad", "whey-protein");
  }

  @Test
  void listsExpiringSoonOrderedByDateAndExcludesExpiredAndNonPerishable() {
    // Clock is fixed at 2026-07-13 (Monday).
    service.upsertManual("whey-protein", new BigDecimal("800"), LocalDate.of(2026, 7, 1));
    service.upsertManual("mystery", new BigDecimal("300"), LocalDate.of(2026, 7, 1));
    // Already expired (2026-07-11)
    service.upsertManual("salad", new BigDecimal("150"), LocalDate.of(2026, 7, 6));
    // Expires day after tomorrow (2026-07-15 -> +2 days)
    service.upsertManual("yogurt", new BigDecimal("300"), LocalDate.of(2026, 7, 8));
    // Expires tomorrow (2026-07-14 -> +1 day)
    service.upsertManual("chicken", new BigDecimal("400"), LocalDate.of(2026, 7, 11));
    // Expires in 5 days (2026-07-18 -> outside default 3-day window)
    service.upsertManual("cheese", new BigDecimal("250"), LocalDate.of(2026, 7, 8));

    List<PantryItemView> expiringSoon = service.listExpiringSoon();
    assertThat(expiringSoon)
        .extracting(
            PantryItemView::foodId, PantryItemView::daysUntilExpiry, PantryItemView::expiringSoon)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("chicken", 1, true),
            org.assertj.core.groups.Tuple.tuple("yogurt", 2, true));

    // Expanding the window to 5 days brings cheese in, still ordered by expiry date.
    assertThat(service.listExpiringSoon(5))
        .extracting(PantryItemView::foodId)
        .containsExactly("chicken", "yogurt", "cheese");

    // listCurrent marks the same items with expiringSoon for the default 3-day window.
    Map<String, PantryItemView> byId =
        service.listCurrent().stream()
            .collect(java.util.stream.Collectors.toMap(PantryItemView::foodId, v -> v));
    assertThat(byId.get("chicken").expiringSoon()).isTrue();
    assertThat(byId.get("yogurt").expiringSoon()).isTrue();
    assertThat(byId.get("cheese").expiringSoon()).isFalse();
    assertThat(byId.get("salad").expiringSoon()).isFalse();
    assertThat(byId.get("salad").expired()).isTrue();
    assertThat(byId.get("whey-protein").expiringSoon()).isFalse();
    assertThat(byId.get("mystery").expiringSoon()).isFalse();
  }

  @Test
  void validatesUnknownFoodNonPositiveGramsMissingDeleteAndExpiringWindow() {
    assertThatThrownBy(() -> service.upsertManual("nope", new BigDecimal("100"), null))
        .isInstanceOf(NotFoundException.class);
    assertThatThrownBy(() -> service.upsertManual("whey-protein", BigDecimal.ZERO, null))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.delete("whey-protein")).isInstanceOf(NotFoundException.class);
    assertThatThrownBy(() -> service.listExpiringSoon(-1)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.listExpiringSoon(366)).isInstanceOf(ValidationException.class);
  }

  private static CatalogFood food(
      String id, String name, Integer shelfLifeDays, boolean nonPerishable) {
    return new CatalogFood(
        id,
        name,
        null,
        100,
        BigDecimal.TEN,
        BigDecimal.TEN,
        BigDecimal.ONE,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        shelfLifeDays,
        nonPerishable);
  }

  private static final class InMemoryPantryRepository implements PantryRepository {
    private final Map<String, StoredPantryItem> store = new HashMap<>();

    @Override
    public List<StoredPantryItem> findAllByOwner(UUID userId) {
      return List.copyOf(store.values());
    }

    @Override
    public Optional<StoredPantryItem> findByOwnerAndFood(UUID userId, String foodId) {
      return Optional.ofNullable(store.get(foodId));
    }

    @Override
    public StoredPantryItem upsert(UUID userId, PantryItem item, Instant updatedAt) {
      String id =
          store.containsKey(item.foodId())
              ? store.get(item.foodId()).id()
              : UUID.randomUUID().toString();
      StoredPantryItem stored = new StoredPantryItem(id, item, updatedAt);
      store.put(item.foodId(), stored);
      return stored;
    }

    @Override
    public boolean deleteByOwnerAndFood(UUID userId, String foodId) {
      return store.remove(foodId) != null;
    }
  }
}
