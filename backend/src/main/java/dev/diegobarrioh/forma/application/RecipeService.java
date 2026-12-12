package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.MealItem;
import dev.diegobarrioh.forma.domain.NutritionCalculator;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Curating recipes (V52).
 *
 * <p>A recipe stores no nutrition, so every read sums it again from the catalog. A dish written a
 * year ago against a food whose macros were corrected last week reports the corrected total, which
 * is the whole reason the sum is not a column.
 *
 * <p>The summing itself is {@link NutritionCalculator}'s, not a second copy: an ingredient is a
 * food and an amount, which is exactly a {@link MealItem}, so the same per-100g arithmetic that
 * computes a logged meal computes a dish. Writing the sum again here is how the two would drift.
 */
@Service
public class RecipeService {

  private final RecipeRepository repository;
  private final FoodCatalogService foods;
  private final StoreProductRepository storeProducts;

  public RecipeService(RecipeRepository repository, FoodCatalogService foods) {
    this(repository, foods, null);
  }

  @Autowired
  public RecipeService(
      RecipeRepository repository, FoodCatalogService foods, StoreProductRepository storeProducts) {
    this.repository = repository;
    this.foods = foods;
    this.storeProducts = storeProducts;
  }

  /** Every recipe, each with what it works out to. */
  public List<ResolvedRecipe> findAll() {
    Map<String, Double> pricePerGram = loadPricePerGram();
    return repository.findAll().stream().map(recipe -> resolve(recipe, pricePerGram)).toList();
  }

  /**
   * One recipe with its totals.
   *
   * @throws NotFoundException when nobody wrote it
   */
  public ResolvedRecipe findById(String id) {
    return resolve(
        repository.find(id).orElseThrow(() -> new NotFoundException("No existe la receta: " + id)),
        loadPricePerGram(),
        foods);
  }

  /**
   * Resuelve una receta para un plan nutricional usando un {@link FoodLookup} ya precargado y sin
   * calcular costes de tienda (que {@link NutritionPlanReader} no usa), evitando escanear {@code
   * store_product} por cada receta de la semana (issue #322).
   */
  Optional<ResolvedRecipe> findOptionalForPlan(String id, FoodLookup foodLookup) {
    return repository.find(id).map(recipe -> resolve(recipe, Map.of(), foodLookup));
  }

  /**
   * Adds a recipe (admin only).
   *
   * @throws ConflictException when the id is taken — it is the dish's stable handle
   * @throws ValidationException when it lists no foods, or lists one the catalog does not have. A
   *     dish with nothing in it totals zero and means nothing
   */
  public ResolvedRecipe create(Recipe recipe) {
    if (repository.find(recipe.id()).isPresent()) {
      throw new ConflictException("Ya existe una receta con ese identificador: " + recipe.id());
    }
    requireUsableIngredients(recipe);
    repository.save(recipe);
    return resolve(recipe, loadPricePerGram());
  }

  /**
   * Replaces the recipe at {@code id} (admin only).
   *
   * <p>The ingredients are replaced whole rather than merged: the form shows the complete list, so
   * what it leaves out is what somebody removed.
   *
   * @throws NotFoundException when nobody wrote it
   */
  public ResolvedRecipe update(String id, Recipe recipe) {
    findById(id);
    requireUsableIngredients(recipe);
    Recipe stored =
        new Recipe(
            id,
            recipe.name(),
            recipe.servings(),
            recipe.notes(),
            recipe.enabled(),
            recipe.ingredients(),
            recipe.createdAt(),
            recipe.updatedAt());
    repository.save(stored);
    return resolve(stored, loadPricePerGram());
  }

  /**
   * Removes a recipe (admin only).
   *
   * @throws NotFoundException when nobody wrote it
   */
  public void delete(String id) {
    if (!repository.delete(id)) {
      throw new NotFoundException("No existe la receta: " + id);
    }
  }

  /**
   * The recipe with its totals worked out from today's catalog.
   *
   * <p>An ingredient whose food has gone is carried in {@code unknownFoodIds} rather than thrown:
   * the foreign key should make it impossible, and if it ever happens a dish with one bad line
   * should still render the rest instead of disappearing.
   */
  private ResolvedRecipe resolve(Recipe recipe, Map<String, Double> pricePerGram) {
    return resolve(recipe, pricePerGram, foods);
  }

  private ResolvedRecipe resolve(
      Recipe recipe, Map<String, Double> pricePerGram, FoodLookup foodLookup) {
    List<MealItem> items = new ArrayList<>();
    List<String> unknown = new ArrayList<>();
    double estimatedCost = 0.0;
    boolean hasPricedIngredient = false;
    for (RecipeIngredient ingredient : recipe.ingredients()) {
      Optional<FoodItem> food = foodLookup.findById(ingredient.foodId());
      if (food.isEmpty()) {
        unknown.add(ingredient.foodId());
        continue;
      }
      // Grams are rounded to whole for the calculation: MealItem counts in whole grams, and a
      // tenth of a gram of oats changes nothing anybody can weigh.
      items.add(
          new MealItem(
              ingredient.foodId(),
              Math.max(
                  1, ingredient.grams().setScale(0, java.math.RoundingMode.HALF_UP).intValue())));
      Double ppg = pricePerGram.get(ingredient.foodId());
      if (ppg != null) {
        estimatedCost += ingredient.grams().doubleValue() * ppg;
        hasPricedIngredient = true;
      }
    }
    NutritionTotals total = totalsOf(items, foodLookup);
    Double totalCostEur = hasPricedIngredient ? round2(estimatedCost) : null;
    Double perServingCostEur =
        hasPricedIngredient ? round2(estimatedCost / recipe.servings()) : null;
    return new ResolvedRecipe(
        recipe,
        total,
        perServing(total, recipe.servings()),
        List.copyOf(unknown),
        totalCostEur,
        perServingCostEur);
  }

  private Map<String, Double> loadPricePerGram() {
    if (storeProducts == null) {
      return Map.of();
    }
    Map<String, Double> result = new HashMap<>();
    for (CatalogStoreProduct product : storeProducts.findAll(null)) {
      if (!product.available()
          || product.foodId() == null
          || product.priceEur() == null
          || product.packageAmount() == null
          || product.packageUnit() == null) {
        continue;
      }
      double grams = packageGrams(product.packageAmount(), product.packageUnit());
      if (grams <= 0) {
        continue;
      }
      double ppg = product.priceEur().doubleValue() / grams;
      result.merge(product.foodId(), ppg, Math::min);
    }
    return result;
  }

  private static double packageGrams(BigDecimal amount, String unit) {
    double value = amount.doubleValue();
    return switch (unit.trim().toLowerCase(Locale.ROOT)) {
      case "g" -> value;
      case "kg", "l" -> value * 1000.0;
      default -> 0.0;
    };
  }

  private static double round2(double value) {
    return Math.round(value * 100.0) / 100.0;
  }

  private NutritionTotals totalsOf(List<MealItem> items, FoodLookup foodLookup) {
    int calories = 0;
    double protein = 0;
    double carbs = 0;
    double fat = 0;
    for (MealItem item : items) {
      // One item at a time through the same calculator a logged meal uses, so a dish and a meal
      // built from the same foods agree to the gram.
      NutritionTotals one = NutritionCalculator.itemTotals(item, foodLookup);
      calories += one.calories();
      protein += one.proteinG();
      carbs += one.carbsG();
      fat += one.fatG();
    }
    return new NutritionTotals(calories, round1(protein), round1(carbs), round1(fat));
  }

  private static NutritionTotals perServing(NutritionTotals total, int servings) {
    return new NutritionTotals(
        Math.round((float) total.calories() / servings),
        round1(total.proteinG() / servings),
        round1(total.carbsG() / servings),
        round1(total.fatG() / servings));
  }

  private static double round1(double value) {
    return Math.round(value * 10.0) / 10.0;
  }

  private void requireUsableIngredients(Recipe recipe) {
    if (recipe.ingredients().isEmpty()) {
      throw new ValidationException("Una receta necesita al menos un alimento: " + recipe.id());
    }
    for (RecipeIngredient ingredient : recipe.ingredients()) {
      if (foods.findById(ingredient.foodId()).isEmpty()) {
        throw new ValidationException("No existe el alimento: " + ingredient.foodId());
      }
    }
  }
}
