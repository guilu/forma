/**
 * Shopping list API calls (FOR-39), built on the shared {@link apiClient} boundary
 * (ADR-006 — no ad-hoc `fetch`). The frontend renders the read model and toggles
 * checked state; it owns no cost/budget rules.
 */
import { apiClient, type ApiClient } from './client';

/** Un uso planificado de un artículo en un día y comida concretos del plan (#304). */
export interface ShoppingItemUse {
  readonly dayOfWeek: string;
  readonly mealType: string;
  readonly mealName: string;
  readonly dishName: string | null;
  readonly grams: number;
}

/** Motivo por el que una comida o línea del plan no queda cubierta por la lista (#305). */
export type ShoppingUncoveredReason =
  'INSTRUCTIONS_ONLY' | 'INSTRUCTIONS_WITH_ITEMS' | 'UNRESOLVED';

/** Una comida o línea del plan que esta lista de la compra no cubre (#305, #324). */
export interface ShoppingUncoveredItem {
  readonly dayOfWeek: string;
  readonly mealType: string;
  readonly mealName: string;
  readonly reason: ShoppingUncoveredReason;
  readonly text: string;
  /** Verdadero cuando un artículo manual de la lista cubre este aviso (#324). */
  readonly coveredManually?: boolean;
}

/** Origen de un artículo en la lista de la compra (#324). */
export type ShoppingItemOrigin = 'PLAN' | 'MANUAL';

/** One checklist item. */
export interface ShoppingItem {
  readonly id: string;
  /** The FOR-36 product id (FOR-106), or `null` for free-text manual items (#324). */
  readonly productId: string | null;
  readonly productName: string;
  /** Resolved product category (FOR-106); `OTROS` when the product has none. */
  readonly category: string;
  readonly quantity: number;
  /** Whether productId resolves to a catalog-backed, editable shopping product. */
  readonly catalogued: boolean;
  /** Unit of measure for {@link quantity} (FOR-108, e.g. `UD`, `G`, `KG`, `L`, `PAQUETE`). */
  readonly unit: string;
  /**
   * Number of servings this line represents (FOR-108); `null` when the resolved product isn't
   * linked to a nutrition food — never fabricated for non-food items.
   */
  readonly servings: number | null;
  /** Null when the item has no known price, whether or not its product is catalogued. */
  readonly estimatedCostEur: number | null;
  readonly checked: boolean;
  /**
   * Provider link-out/add-to-cart URL (FOR-108/FOR-109); absent/`null` when
   * the resolved product has none — the link-out control is omitted for
   * that row, never shown disabled (FOR-118). Optional (not required) so
   * fixtures predating this field across the app don't need updating.
   */
  readonly productUrl?: string | null;
  readonly packageSize?: string | null;
  readonly unitPriceEur?: number | null;
  readonly imageUrl?: string | null;
  /** Total semanal en gramos que pide el plan para este artículo; nulo si no viene del plan. */
  readonly requiredGrams?: number | null;
  /** Días y comidas del plan donde se usa este artículo; vacío en catálogo o manuales. */
  readonly uses?: readonly ShoppingItemUse[];
  /**
   * Indica si {@link quantity} se calculó a partir de los gramos del plan y del envase/peso por
   * unidad (#306). Cuando es `false`, la cantidad es un 1 provisional y la pantalla lo señala como
   * «Cantidad sin calcular».
   */
  readonly quantityCalculated?: boolean;
  /** Identificador del alimento del catálogo cuando proviene del plan o producto enlazado (#307). */
  readonly foodId?: string | null;
  /** Gramos descontados de la despensa no caducada al generar esta lista (#307). */
  readonly pantryDeductedGrams?: number;
  /** Verdadero cuando la despensa cubre toda la necesidad semanal (`quantity === 0`, #307). */
  readonly coveredByPantry?: boolean;
  /** Fecha ISO de última sincronización o comprobación del precio (#318); nulo si nunca consta. */
  readonly priceSyncedAt?: string | null;
  /** Días completos transcurridos desde {@link priceSyncedAt} (#318); nulo si no consta fecha. */
  readonly priceAgeDays?: number | null;
  /** Verdadero cuando el precio supera el umbral de antigüedad o nunca se ha sincronizado (#318). */
  readonly priceStale?: boolean;
  /** Falso cuando el producto del catálogo ya no está disponible en la tienda (#318). */
  readonly productAvailable?: boolean;
  /** Origen del artículo: generado desde el plan/catálogo (`PLAN`) o añadido a mano (`MANUAL`, #324). */
  readonly origin?: ShoppingItemOrigin;
}

/** Payload para añadir un artículo manual a la lista activa (#324). */
export interface AddManualShoppingItemInput {
  readonly storeProductId?: string;
  readonly foodId?: string;
  readonly name?: string;
  readonly quantity: number;
  readonly unit?: string;
  readonly uncoveredText?: string;
}

/** Weekly + monthly budget, separating weekly purchase from real weekly plan consumption (#307). */
export interface ShoppingBudget {
  readonly weeklyEur: number;
  readonly monthlyEur: number;
  readonly weeklyThresholdEur?: number;
  readonly overThreshold?: boolean;
  /** «Coste de lo que comes esta semana» (coste real del plan); nulo si no hay consumo calculable. */
  readonly weeklyConsumptionEur?: number | null;
  /** Artículos del plan omitidos del coste real por falta de precio o envase convertible. */
  readonly consumptionOmittedItems?: number;
}

/** Origen de una existencia en despensa (#307). */
export type PantryItemSource = 'AUTO' | 'MANUAL';

/** De dónde salió el consumo descontado al calcular una existencia automática (#325). */
export type PantryConsumptionSource = 'DIARY' | 'PLAN' | 'MIXED';

/** Existencia de un alimento en la despensa del usuario (#307, #325, #326). */
export interface PantryItem {
  readonly id: string;
  readonly foodId: string;
  readonly foodName: string;
  readonly grams: number;
  readonly addedOn: string;
  readonly expiresOn: string | null;
  readonly expired: boolean;
  readonly expiringSoon: boolean;
  readonly daysUntilExpiry: number | null;
  readonly source: PantryItemSource;
  /** Origen del consumo descontado en existencias automáticas; nulo en manuales (#325). */
  readonly consumptionSource: PantryConsumptionSource | null;
  readonly shelfLifeDays: number | null;
  readonly nonPerishable: boolean;
}

/** De dónde salió la lista de la compra: del plan nutricional activo o del catálogo completo. */
export type ShoppingListSource = 'PLAN' | 'CATALOG';

/** The weekly shopping list with its budget. */
export interface ShoppingList {
  readonly weekStartDate: string;
  readonly status: string;
  readonly items: ShoppingItem[];
  readonly budget: ShoppingBudget;
  /** Nulo mientras la cuenta no haya generado su lista: no hay nada que fechar. */
  readonly generatedAt: string | null;
  /** Origen de la lista (`PLAN` o `CATALOG`); nulo mientras no exista lista generada. */
  readonly source: ShoppingListSource | null;
  /** Id del plan del que salió la lista cuando `source === 'PLAN'`, o nulo si fue borrado/catálogo. */
  readonly sourcePlanId: string | null;
  /** Nombre del plan del que salió la lista cuando sigue existiendo. */
  readonly sourcePlanName: string | null;
  /** Verdadero si el plan activo cambió o se modificó tras generar la lista. */
  readonly stale: boolean;
  /** Comidas con instrucciones o líneas sin resolver que la lista no cubre (#305). */
  readonly uncovered?: readonly ShoppingUncoveredItem[];
}

/** The updated item returned by the check toggle. */
export interface CheckedResult {
  readonly id: string;
  readonly checked: boolean;
}

/**
 * The updated item returned by a quantity edit (FOR-109): the backend
 * recalculates {@link QuantityResult.estimatedCostEur} — the frontend never
 * computes it client-side (ADR-006).
 */
export interface QuantityResult {
  readonly id: string;
  readonly quantity: number;
  readonly estimatedCostEur: number | null;
  readonly unit: string;
}

/**
 * A shopping product (FOR-36) — the price/URL reference the checklist items
 * point to. `GET /api/v1/shopping/list` items carry {@link ShoppingItem.productId}
 * directly (FOR-106), so callers resolve the product by id, not by name.
 */
export interface ShoppingProduct {
  readonly id: string;
  readonly name: string;
  readonly url?: string;
  readonly packageSize?: string;
  readonly estimatedPriceEur: number;
  readonly pricePerUnitEur?: number;
  readonly linkedFoodItemId?: string;
  readonly lastCheckedAt?: string;
  readonly notes?: string;
}

/** Fields accepted by create/update (FOR-36 `ShoppingProductRequest` mirror). */
export interface ShoppingProductInput {
  readonly name: string;
  readonly url?: string;
  readonly packageSize?: string;
  readonly estimatedPriceEur: number;
  readonly pricePerUnitEur?: number;
  readonly linkedFoodItemId?: string;
  readonly notes?: string;
}

/** Fetches the current week's shopping list + budget. */
export function getShoppingList(client: ApiClient = apiClient): Promise<ShoppingList> {
  return client.request<ShoppingList>('/api/v1/shopping/list');
}

/** Sets an item's checked state. */
export function setItemChecked(
  itemId: string,
  checked: boolean,
  client: ApiClient = apiClient,
): Promise<CheckedResult> {
  return client.request<CheckedResult>(
    `/api/v1/shopping/list/items/${encodeURIComponent(itemId)}/checked`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ checked }),
    },
  );
}

/**
 * Rebuilds the active list from the current product catalog (FOR-109);
 * resets checked state and stamps a new {@link ShoppingList.generatedAt}.
 * Returns the full rebuilt list, since every item may change.
 */
export function regenerateShoppingList(client: ApiClient = apiClient): Promise<ShoppingList> {
  return client.request<ShoppingList>('/api/v1/shopping/list/regenerate', { method: 'POST' });
}

/** Adds a manual item (store product, catalog food, or free text) to the active list (#324). */
export function addManualShoppingItem(
  input: AddManualShoppingItemInput,
  client: ApiClient = apiClient,
): Promise<ShoppingList> {
  return client.request<ShoppingList>('/api/v1/shopping/list/items', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
  });
}

/** Edits an item's quantity (FOR-109); the backend recalculates {@link QuantityResult.estimatedCostEur}. */
export function updateItemQuantity(
  itemId: string,
  quantity: number,
  client: ApiClient = apiClient,
): Promise<QuantityResult> {
  return client.request<QuantityResult>(
    `/api/v1/shopping/list/items/${encodeURIComponent(itemId)}`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ quantity }),
    },
  );
}

/** Lists shopping products (FOR-36), ordered by name. */
export function listShoppingProducts(client: ApiClient = apiClient): Promise<ShoppingProduct[]> {
  return client.request<ShoppingProduct[]>('/api/v1/shopping/products');
}

/** Updates a shopping product's fields (FOR-36) — used for the price/URL edit entry point. */
export function updateShoppingProduct(
  id: string,
  input: ShoppingProductInput,
  client: ApiClient = apiClient,
): Promise<ShoppingProduct> {
  return client.request<ShoppingProduct>(`/api/v1/shopping/products/${encodeURIComponent(id)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
  });
}

/** Removes an item from the active shopping list (e.g. already in pantry). */
export function deleteShoppingItem(itemId: string, client: ApiClient = apiClient): Promise<void> {
  return client.request<void>(`/api/v1/shopping/list/items/${encodeURIComponent(itemId)}`, {
    method: 'DELETE',
  });
}

/** Lists the caller's current pantry entries (#307). */
export function listPantryItems(client: ApiClient = apiClient): Promise<PantryItem[]> {
  return client.request<PantryItem[]>('/api/v1/shopping/pantry');
}

/**
 * Lists the caller's non-expired pantry entries expiring soon (#326), ordered by expiry date.
 * When {@code days} is omitted the backend applies its default window (3 days).
 */
export function listExpiringSoonPantryItems(
  days?: number,
  client: ApiClient = apiClient,
): Promise<PantryItem[]> {
  const path =
    days === undefined
      ? '/api/v1/shopping/pantry/expiring-soon'
      : `/api/v1/shopping/pantry/expiring-soon?days=${encodeURIComponent(days)}`;
  return client.request<PantryItem[]>(path);
}

/** Adds or manually corrects a food's grams in the caller's pantry (#307). */
export function upsertPantryItem(
  foodId: string,
  grams: number,
  addedOn?: string,
  client: ApiClient = apiClient,
): Promise<PantryItem> {
  const payload = addedOn ? { grams, addedOn } : { grams };
  return client.request<PantryItem>(`/api/v1/shopping/pantry/${encodeURIComponent(foodId)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
}

/** Deletes a food from the caller's pantry (#307). */
export function deletePantryItem(foodId: string, client: ApiClient = apiClient): Promise<void> {
  return client.request<void>(`/api/v1/shopping/pantry/${encodeURIComponent(foodId)}`, {
    method: 'DELETE',
  });
}
