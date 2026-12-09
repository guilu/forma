package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Application use cases for viewing and manually maintaining the caller's pantry (issue #307).
 *
 * <p>Every operation is strictly owner-scoped via {@link CurrentUserProvider} (ADR-012). Expiry
 * dates for manual entries are derived from the food's configured {@link
 * dev.diegobarrioh.forma.domain.FoodShelfLife} on {@code food_catalog}.
 */
@Service
public class PantryService {

  private final PantryRepository pantryRepository;
  private final FoodCatalogRepository foodCatalogRepository;
  private final CurrentUserProvider currentUserProvider;
  private final Clock clock;

  public PantryService(
      PantryRepository pantryRepository,
      FoodCatalogRepository foodCatalogRepository,
      CurrentUserProvider currentUserProvider,
      Clock clock) {
    this.pantryRepository = pantryRepository;
    this.foodCatalogRepository = foodCatalogRepository;
    this.currentUserProvider = currentUserProvider;
    this.clock = clock;
  }

  /** Lists all pantry entries owned by the caller, resolved with food names and expiry flags. */
  public List<PantryItemView> listCurrent() {
    UUID userId = currentUserProvider.currentUserId();
    LocalDate today = LocalDate.now(clock);
    Map<String, CatalogFood> foodsById =
        foodCatalogRepository.findAll().stream()
            .collect(Collectors.toMap(CatalogFood::id, food -> food));

    return pantryRepository.findAllByOwner(userId).stream()
        .map(stored -> toView(stored, foodsById.get(stored.item().foodId()), today))
        .sorted(Comparator.comparing(view -> view.foodName().toLowerCase(Locale.ROOT)))
        .toList();
  }

  /**
   * Adds or manually corrects a pantry entry for {@code foodId}.
   *
   * @throws NotFoundException when {@code foodId} does not exist in {@code food_catalog}
   * @throws ValidationException when {@code grams} is null or not strictly positive
   */
  public PantryItemView upsertManual(String foodId, BigDecimal grams, LocalDate addedOn) {
    if (grams == null || grams.signum() <= 0) {
      throw new ValidationException("Los gramos deben ser mayores que cero.");
    }
    CatalogFood food =
        foodCatalogRepository
            .findById(foodId)
            .orElseThrow(() -> new NotFoundException("No existe el alimento: " + foodId));

    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate today = LocalDate.ofInstant(now, clock.getZone());
    LocalDate effectiveAddedOn = addedOn != null ? addedOn : today;
    LocalDate expiresOn = food.shelfLife().expiresOn(effectiveAddedOn).orElse(null);

    PantryItem item =
        new PantryItem(food.id(), grams, effectiveAddedOn, expiresOn, PantryItemSource.MANUAL);
    StoredPantryItem saved =
        pantryRepository.upsert(currentUserProvider.currentUserId(), item, now);
    return toView(saved, food, today);
  }

  /**
   * Deletes the caller's pantry entry for {@code foodId}.
   *
   * @throws NotFoundException when the caller has no pantry entry for that food
   */
  public void delete(String foodId) {
    if (!pantryRepository.deleteByOwnerAndFood(currentUserProvider.currentUserId(), foodId)) {
      throw new NotFoundException("No hay existencias en despensa para el alimento: " + foodId);
    }
  }

  private static PantryItemView toView(
      StoredPantryItem stored, CatalogFood food, LocalDate referenceDate) {
    PantryItem item = stored.item();
    String foodName = food == null ? item.foodId() : food.name();
    Integer shelfLifeDays = food == null ? null : food.shelfLifeDays();
    boolean nonPerishable = food != null && food.nonPerishable();
    return new PantryItemView(
        stored.id(),
        item.foodId(),
        foodName,
        item.grams(),
        item.addedOn(),
        item.expiresOn(),
        item.isExpiredOn(referenceDate),
        item.source(),
        shelfLifeDays,
        nonPerishable);
  }
}
