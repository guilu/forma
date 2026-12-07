package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodItem;
import java.util.List;
import java.util.Objects;

/** One food the plan agent is allowed to name, built from FORMA's own application/domain types. */
public record PlanCatalogEntry(
    FoodItem food, String preparation, List<FoodServing> servings, List<String> tags) {

  public PlanCatalogEntry {
    Objects.requireNonNull(food, "food must not be null");
    servings = servings == null ? List.of() : List.copyOf(servings);
    tags = tags == null ? List.of() : List.copyOf(tags);
  }

  public PlanCatalogEntry(FoodItem food, String preparation, List<FoodServing> servings) {
    this(food, preparation, servings, List.of());
  }
}
