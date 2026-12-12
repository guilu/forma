package dev.diegobarrioh.forma.delivery.shopping;

import dev.diegobarrioh.forma.application.PantryService;
import dev.diegobarrioh.forma.delivery.ApiPaths;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-user pantry endpoints (issues #307, #326) under {@link ApiPaths#V1}{@code /shopping/pantry}:
 * list current stock (with expiry status), list items expiring soon, manually add/correct grams for
 * a food, and remove entries.
 *
 * <p>Thin controller (ADR-001, ADR-005): delegates all validation and owner-scoping to {@link
 * PantryService}.
 */
@RestController
@RequestMapping(ApiPaths.V1 + "/shopping/pantry")
public class PantryController {

  private final PantryService service;

  public PantryController(PantryService service) {
    this.service = service;
  }

  /** Lists the caller's pantry entries ordered by food name. */
  @GetMapping
  public List<PantryItemResponse> list() {
    return service.listCurrent().stream().map(PantryItemResponse::from).toList();
  }

  /**
   * Lists the caller's non-expired pantry entries expiring within the next {@code days} days
   * (default 3), ordered by expiry date ascending (issue #326).
   */
  @GetMapping("/expiring-soon")
  public List<PantryItemResponse> listExpiringSoon(@RequestParam(defaultValue = "3") int days) {
    return service.listExpiringSoon(days).stream().map(PantryItemResponse::from).toList();
  }

  /** Adds or manually adjusts the caller's pantry stock for {@code foodId}. */
  @PutMapping("/{foodId}")
  public PantryItemResponse upsert(
      @PathVariable String foodId, @Valid @RequestBody UpsertPantryItemRequest request) {
    return PantryItemResponse.from(
        service.upsertManual(foodId, request.grams(), request.addedOn()));
  }

  /** Removes the caller's pantry entry for {@code foodId}. */
  @DeleteMapping("/{foodId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable String foodId) {
    service.delete(foodId);
  }
}
