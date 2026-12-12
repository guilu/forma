import type {
  PantryConsumptionSource,
  PantryItem,
  ShoppingItem,
  ShoppingItemUse,
  ShoppingUncoveredItem,
  ShoppingUncoveredReason,
} from '../api/shopping';
import { measure } from '../format/measures';

/**
 * Item-display formatting helpers for {@link ShoppingPage} (FOR-117): a
 * display label for `ShoppingItem.unit` and a consistent formatter for
 * `ShoppingList.generatedAt`. Split out of the component file so this pure
 * logic is directly unit-testable and the component file keeps exporting
 * only the component (`react-refresh/only-export-components`), matching the
 * sibling `shoppingCategories.ts` convention (FOR-111).
 */

/**
 * Human-readable labels for the FOR-108 `ShoppingUnit` enum (backend:
 * `UD`, `G`, `KG`, `L`, `PAQUETE`), mirroring the `CATEGORY_LABELS`
 * display-only mapping pattern in `shoppingCategories.ts`. A closed enum
 * label lookup, not unit conversion — the numeric quantity itself is
 * rendered exactly as the backend returns it (ADR-006).
 */
const UNIT_LABELS: ReadonlyMap<string, string> = new Map([
  // FOR-164: labels match the shopping mockup's dedicated UNIDAD column
  // (`unidades`, `g`, `kg`, `L`, `paquetes`) now that unit no longer renders
  // inline with the quantity number.
  ['UD', 'unidades'],
  ['G', 'g'],
  ['KG', 'kg'],
  ['L', 'L'],
  ['PAQUETE', 'paquetes'],
]);

/**
 * Display label for a `unit` value. Falls back to the raw value when the
 * frontend doesn't have a specific label for it yet (spec.md edge case: an
 * unrecognized/future unit renders as-is rather than crashing or hiding it).
 */
export function unitLabel(unit: string): string {
  return UNIT_LABELS.get(unit) ?? unit;
}

/**
 * Same day/month/hour/minute pattern as `IntegrationsSection`'s
 * `lastSyncFormatter` — reused here for `ShoppingList.generatedAt` so the
 * "Generada" tile matches how the app formats other timestamps.
 */
const generatedAtFormatter = new Intl.DateTimeFormat('es-ES', {
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
});

/** Formats `ShoppingList.generatedAt` for the "Generada" tile. */
export function formatGeneratedAt(iso: string): string {
  return generatedAtFormatter.format(new Date(iso));
}

const monthYearFormatter = new Intl.DateTimeFormat('es-ES', {
  month: 'long',
  year: 'numeric',
});

/** Formats a Monday `YYYY-MM-DD` date into "Semana del D - D mes YYYY". */
export function formatWeekRange(weekStartDate: string): string {
  const start = new Date(`${weekStartDate}T00:00:00Z`);
  if (Number.isNaN(start.getTime())) {
    return weekStartDate;
  }
  const end = new Date(start);
  end.setUTCDate(start.getUTCDate() + 6);
  const monthLabel = monthYearFormatter.format(end);
  return `Semana del ${start.getUTCDate()} - ${end.getUTCDate()} ${monthLabel}`;
}

/**
 * Sums the per-item `servings` for the "Porciones" summary tile (FOR-164),
 * skipping non-food items whose `servings` is `null`. This is a display-only
 * aggregate of the numbers the backend already returns per line (ADR-006, no
 * nutrition math here); items without servings simply don't contribute, so a
 * list of only non-food items totals `0` rather than a fabricated figure.
 */
export function totalServings(items: readonly { readonly servings: number | null }[]): number {
  return items.reduce((sum, item) => sum + (item.servings ?? 0), 0);
}

/**
 * Short unit labels for the dashboard's preview card, where the name of a
 * product and its quantity share one narrow row.
 *
 * <p>Only the two long ones shrink: "unidades" and "paquetes" are the labels
 * that pushed a product name into an ellipsis for a word that says nothing the
 * number beside it did not. Grams, kilos and litres are already abbreviations,
 * so they stay exactly as the full list prints them — the same value in two
 * spellings would be worse than a long word.
 */
const SHORT_UNIT_LABELS: ReadonlyMap<string, string> = new Map([
  ['UD', 'u'],
  ['PAQUETE', 'paq.'],
]);

/** Display label for a `unit` where the row is narrow. Falls back to {@link unitLabel}. */
export function shortUnitLabel(unit: string): string {
  return SHORT_UNIT_LABELS.get(unit) ?? unitLabel(unit);
}

/**
 * Splits a product name into the word it is called and everything qualifying it:
 * "Atún claro al natural Hacendado" is an atún, and the rest is which one.
 *
 * <p>Crude on purpose — the catalog has no brand or variety fields, only one
 * free-text name — but it holds for how those names are actually written, which
 * is head noun first. A single-word name leaves no qualifier and renders as one
 * line rather than as a name with an empty second row under it.
 */
export function splitProductName(name: string): { readonly head: string; readonly rest: string } {
  const trimmed = name.trim();
  const firstSpace = trimmed.indexOf(' ');
  return firstSpace === -1
    ? { head: trimmed, rest: '' }
    : { head: trimmed.slice(0, firstSpace), rest: trimmed.slice(firstSpace + 1) };
}

const SHORT_DAY_LABELS: ReadonlyMap<string, string> = new Map([
  ['MONDAY', 'Lun'],
  ['TUESDAY', 'Mar'],
  ['WEDNESDAY', 'Mié'],
  ['THURSDAY', 'Jue'],
  ['FRIDAY', 'Vie'],
  ['SATURDAY', 'Sáb'],
  ['SUNDAY', 'Dom'],
]);

const MEAL_TYPE_LABELS: ReadonlyMap<string, string> = new Map([
  ['BREAKFAST', 'Desayuno'],
  ['MID_MORNING', 'Media mañana'],
  ['LUNCH', 'Comida'],
  ['SNACK', 'Merienda'],
  ['PRE_WORKOUT', 'Pre-entreno'],
  ['POST_WORKOUT', 'Post-entreno'],
  ['DINNER', 'Cena'],
]);

/** Etiqueta corta en castellano para un día de la semana (`MONDAY` -> `Lun`). */
export function shortDayLabel(dayOfWeek: string): string {
  return SHORT_DAY_LABELS.get(dayOfWeek) ?? dayOfWeek;
}

/** Nombre visible de una comida del plan, con respaldo por tipo si viene vacío. */
export function mealDisplayName(mealName: string, mealType: string): string {
  const trimmed = mealName.trim();
  return trimmed || (MEAL_TYPE_LABELS.get(mealType) ?? mealType);
}

/** Formatea gramos requeridos por el plan siguiendo `format/measures.ts` (`2100 g`, `280.5 g`). */
export function formatPlanGrams(grams: number): string {
  return `${measure(grams, 1)} g`;
}

/**
 * Resumen compacto de lo que pide el plan frente a lo comprado para un artículo:
 * «2100 g pedidos · 3 × 1 kg» cuando el envase se conoce, o «680 g pedidos» si no.
 * Devuelve `null` para artículos sin gramos pedidos del plan (catálogo o manuales).
 */
export function formatPlanCoverage(
  item: Pick<
    ShoppingItem,
    'requiredGrams' | 'quantity' | 'packageSize' | 'unit' | 'quantityCalculated' | 'coveredByPantry'
  >,
): string | null {
  if (item.requiredGrams == null) {
    return null;
  }
  const needed = `${formatPlanGrams(item.requiredGrams)} pedidos`;
  if (item.coveredByPantry) {
    return `${needed} · cubierto por la despensa`;
  }
  if (item.quantityCalculated === false) {
    return needed;
  }
  const pkg = item.packageSize?.trim();
  if (pkg) {
    return `${needed} · ${item.quantity} × ${pkg}`;
  }
  if (item.unit === 'G' || item.unit === 'KG' || item.unit === 'L') {
    return `${needed} · ${item.quantity} ${unitLabel(item.unit)}`;
  }
  return needed;
}

/** Etiqueta corta de descuento por despensa en una fila de Compra («600 g en despensa»). */
export function formatPantryDeduction(grams: number | undefined): string | null {
  if (grams == null || grams <= 0) {
    return null;
  }
  return `${formatPlanGrams(grams)} en despensa`;
}

/**
 * Etiqueta legible de antigüedad del precio cuando el backend marca el precio como antiguo o sin
 * sincronizar (#318). Devuelve `null` para artículos sin precio o con precio al día.
 */
export function formatPriceStaleness(
  item: Pick<ShoppingItem, 'estimatedCostEur' | 'priceStale' | 'priceAgeDays'>,
): string | null {
  if (item.estimatedCostEur === null || !item.priceStale) {
    return null;
  }
  if (item.priceAgeDays == null) {
    return 'Precio sin sincronizar';
  }
  return item.priceAgeDays === 1
    ? 'Precio de hace 1 día'
    : `Precio de hace ${item.priceAgeDays} días`;
}

const shortDateFormatter = new Intl.DateTimeFormat('es-ES', {
  day: 'numeric',
  month: 'short',
  timeZone: 'UTC',
});

const weekdayFormatter = new Intl.DateTimeFormat('es-ES', {
  weekday: 'long',
  timeZone: 'UTC',
});

/** Formatea una fecha ISO `YYYY-MM-DD` de forma compacta («16 jul»). */
export function formatShortDate(isoDate: string): string {
  const parsed = new Date(`${isoDate}T00:00:00Z`);
  return Number.isNaN(parsed.getTime()) ? isoDate : shortDateFormatter.format(parsed);
}

/**
 * Etiqueta corta de cuándo caduca una existencia próxima a vencer (#326):
 * «hoy», «mañana», el día de la semana («jueves») hasta 6 días, o la fecha corta más allá.
 * Usa `daysUntilExpiry` calculado en el backend con el `Clock` para no depender del reloj local.
 */
export function formatExpiringSoonWhen(
  item: Pick<PantryItem, 'expiresOn' | 'daysUntilExpiry'>,
): string | null {
  if (!item.expiresOn) {
    return null;
  }
  if (item.daysUntilExpiry === 0) {
    return 'hoy';
  }
  if (item.daysUntilExpiry === 1) {
    return 'mañana';
  }
  if (item.daysUntilExpiry != null && item.daysUntilExpiry >= 2 && item.daysUntilExpiry <= 6) {
    const parsed = new Date(`${item.expiresOn}T00:00:00Z`);
    if (!Number.isNaN(parsed.getTime())) {
      return weekdayFormatter.format(parsed).toLowerCase();
    }
  }
  return formatShortDate(item.expiresOn);
}

/**
 * Lista compacta para el aviso del widget de Compra en el Dashboard (#326):
 * «Pechuga de pollo (mañana), Yogur natural (jueves)».
 */
export function formatExpiringSoonList(
  items: readonly Pick<PantryItem, 'foodName' | 'expiresOn' | 'daysUntilExpiry'>[],
): string {
  return items
    .map((item) => {
      const when = formatExpiringSoonWhen(item);
      return when ? `${item.foodName} (${when})` : item.foodName;
    })
    .join(', ');
}

/** Texto legible de caducidad para una existencia de despensa (#307, #326). */
export function formatPantryExpiry(
  item: Pick<PantryItem, 'expiresOn' | 'expired' | 'nonPerishable'> & {
    readonly expiringSoon?: boolean;
    readonly daysUntilExpiry?: number | null;
  },
): string {
  if (item.expiresOn) {
    const label = formatShortDate(item.expiresOn);
    if (item.expired) {
      return `Caducado, ya no se descuenta (${label})`;
    }
    if (item.expiringSoon) {
      const when = formatExpiringSoonWhen({
        expiresOn: item.expiresOn,
        daysUntilExpiry: item.daysUntilExpiry ?? null,
      });
      if (when === 'hoy' || when === 'mañana') {
        return `Caduca ${when} (${label})`;
      }
      if (when && when !== label) {
        return `Caduca el ${when} (${label})`;
      }
    }
    return `Caduca el ${label}`;
  }
  return item.nonPerishable ? 'Sin caducidad' : 'Sin caducidad definida';
}

/**
 * Etiqueta legible de dónde salió el consumo descontado en una existencia automática de despensa
 * (#325): «según tu diario», «según el plan» o «según tu diario y el plan».
 */
export function formatPantryConsumptionSource(
  source: PantryConsumptionSource | null | undefined,
): string | null {
  switch (source) {
    case 'DIARY':
      return 'según tu diario';
    case 'PLAN':
      return 'según el plan';
    case 'MIXED':
      return 'según tu diario y el plan';
    default:
      return null;
  }
}

/**
 * Línea de ayuda de la sección Despensa (#325): explica que al cambiar de semana se descuenta lo
 * comido según el diario (o según el plan en los días sin registros) y resume de dónde salen las
 * existencias automáticas actuales cuando las hay.
 */
export function formatPantrySubtitle(
  items: readonly Pick<PantryItem, 'source' | 'consumptionSource'>[],
): string {
  const base =
    'Al cambiar de semana se descuenta lo que comes según tu diario (en los días sin registros, según el plan).';
  const autoSources = new Set(
    items
      .filter((item) => item.source === 'AUTO' && item.consumptionSource != null)
      .map((item) => item.consumptionSource),
  );
  if (autoSources.size === 0) {
    return `${base} Si algo no cuadra, ajústalo aquí y regenera la lista.`;
  }
  if (autoSources.size === 1 && autoSources.has('DIARY')) {
    return `${base} Lo descontado en tus existencias automáticas sale según tu diario.`;
  }
  if (autoSources.size === 1 && autoSources.has('PLAN')) {
    return `${base} Lo descontado en tus existencias automáticas sale según el plan.`;
  }
  return `${base} Lo descontado en tus existencias automáticas sale según tu diario y el plan.`;
}

/** Subtítulo de la tarjeta «Coste de lo que comes» indicando omisiones si las hay (#307). */
export function formatConsumptionUnit(omittedItems: number | undefined): string {
  const omitted = omittedItems ?? 0;
  if (omitted === 1) {
    return 'coste del plan · omite 1 sin dato';
  }
  if (omitted > 1) {
    return `coste del plan · omite ${omitted} sin dato`;
  }
  return 'coste real del plan semanal';
}

/** Línea legible de un uso concreto del plan: «Lun · Comida · 300 g». */
export function formatItemUseSlot(use: ShoppingItemUse): string {
  return `${shortDayLabel(use.dayOfWeek)} · ${mealDisplayName(use.mealName, use.mealType)} · ${formatPlanGrams(use.grams)}`;
}

/** Día y comida de una entrada no cubierta: «Dom · Comida». */
export function formatUncoveredSlot(
  entry: Pick<ShoppingUncoveredItem, 'dayOfWeek' | 'mealName' | 'mealType'>,
): string {
  return `${shortDayLabel(entry.dayOfWeek)} · ${mealDisplayName(entry.mealName, entry.mealType)}`;
}

/**
 * Agrupación solo visual de entradas no cubiertas con idéntico motivo y texto (#305).
 * Los datos llegan siempre una entrada por comida desde el backend; agrupar repeticiones
 * exactas (como las 7 piezas de fruta semanales) mantiene compacto el aviso en móvil.
 */
export interface UncoveredGroup {
  readonly key: string;
  readonly reason: ShoppingUncoveredReason;
  readonly text: string;
  readonly entries: readonly ShoppingUncoveredItem[];
  readonly slots: readonly string[];
  readonly coveredManually: boolean;
}

export function groupUncoveredItems(
  items: readonly ShoppingUncoveredItem[],
): readonly UncoveredGroup[] {
  const groups = new Map<
    string,
    {
      readonly reason: ShoppingUncoveredReason;
      readonly text: string;
      readonly entries: ShoppingUncoveredItem[];
      readonly slots: string[];
      coveredManually: boolean;
    }
  >();

  for (const item of items) {
    const text = item.text.trim();
    const key = `${item.reason}::${text}`;
    const existing = groups.get(key);
    const slot = formatUncoveredSlot(item);
    const covered = item.coveredManually === true;
    if (existing) {
      existing.entries.push(item);
      existing.slots.push(slot);
      existing.coveredManually = existing.coveredManually || covered;
    } else {
      groups.set(key, {
        reason: item.reason,
        text,
        entries: [item],
        slots: [slot],
        coveredManually: covered,
      });
    }
  }

  return Array.from(groups.entries(), ([key, value]) => ({
    key,
    reason: value.reason,
    text: value.text,
    entries: value.entries,
    slots: value.slots,
    coveredManually: value.coveredManually,
  }));
}

/**
 * Propone un nombre editable para el formulario de artículo manual cuando se abre desde un aviso
 * de comida no cubierta (#324): quita prefijos técnicos y se queda con la primera frase si hay
 * notas explicativas detrás.
 */
export function suggestManualNameFromUncovered(text: string): string {
  const cleaned = text
    .trim()
    .replace(/^(?:Alimento no encontrado|Receta no encontrada)\s*:\s*/i, '');
  const sentenceBreak = cleaned.indexOf('. ');
  const firstSentence = sentenceBreak > 0 ? cleaned.slice(0, sentenceBreak) : cleaned;
  return firstSentence.replace(/\.+$/, '').trim().slice(0, 200);
}
