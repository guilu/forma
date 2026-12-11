import type { ShoppingCategory } from '../../api/storeProducts';
import { euro } from '../../format/measures';

/** The grocery aisles, shared with the shopping list's own grouping (V7). */
export const SHOPPING_CATEGORY_LABELS: Record<ShoppingCategory, string> = {
  FRUTAS_Y_VERDURAS: 'Frutas y verduras',
  PROTEINAS: 'Proteínas',
  LACTEOS_Y_HUEVOS: 'Lácteos y huevos',
  CEREALES_Y_LEGUMBRES: 'Cereales y legumbres',
  GRASAS_Y_ACEITES: 'Grasas y aceites',
  OTROS: 'Otros',
};

export const SHOPPING_CATEGORY_OPTIONS = Object.keys(
  SHOPPING_CATEGORY_LABELS,
) as ShoppingCategory[];

/** A glyph per aisle, so a phone row is scannable by shape before it is read. */
const CATEGORY_GLYPHS: Record<ShoppingCategory, string> = {
  FRUTAS_Y_VERDURAS: '🥦',
  PROTEINAS: '🍗',
  LACTEOS_Y_HUEVOS: '🥛',
  CEREALES_Y_LEGUMBRES: '🌾',
  GRASAS_Y_ACEITES: '🫒',
  OTROS: '🛒',
};

export const shoppingCategoryGlyph = (category: ShoppingCategory) => CATEGORY_GLYPHS[category];

/**
 * Prices are money: two decimals and a euro sign — never a bare number. How
 * they are written is `format/measures`' business, not this file's. An absent
 * price stays absent; a product nobody has priced is a real state and a 0 €
 * would be a claim about it.
 */
export const priceLabel = (priceEur?: number) =>
  priceEur === undefined || priceEur === null ? '—' : euro(priceEur);

const lastSyncedFormatter = new Intl.DateTimeFormat('es-ES', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
});

const lastSyncedDetailFormatter = new Intl.DateTimeFormat('es-ES', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
});

/** Fecha legible de la última sincronización con la tienda (#318). */
export function formatLastSyncedAt(iso?: string | null): string | null {
  if (!iso) {
    return null;
  }
  const parsed = new Date(iso);
  return Number.isNaN(parsed.getTime()) ? iso : lastSyncedFormatter.format(parsed);
}

/** Fecha y hora completa para el tooltip de sincronización (#318). */
export function formatLastSyncedTitle(iso?: string | null): string | undefined {
  if (!iso) {
    return undefined;
  }
  const parsed = new Date(iso);
  return Number.isNaN(parsed.getTime()) ? undefined : lastSyncedDetailFormatter.format(parsed);
}

/** Ayuda mostrada para productos creados a mano sin origen en tienda (#330). */
export const MANUAL_SYNC_HELP = 'Creado a mano, sin producto de tienda';

/** Etiqueta de última sincronización para tabla y vista móvil de Administrar → Tienda (#318, #330). */
export function syncLabel(product: {
  readonly externalId?: string;
  readonly lastSyncedAt?: string;
}): string {
  const formatted = formatLastSyncedAt(product.lastSyncedAt);
  if (formatted) {
    return formatted;
  }
  return product.externalId ? 'Sin sincronizar' : 'No sincroniza';
}

/** Resumen legible del refresco masivo de precios (#330). */
export function formatRefreshSummary(counts: {
  readonly refreshed: number;
  readonly unavailable: number;
  readonly failed: number;
}): string {
  const updated = counts.refreshed === 1 ? '1 actualizado' : `${counts.refreshed} actualizados`;
  const unavailable =
    counts.unavailable === 1 ? '1 no disponible' : `${counts.unavailable} no disponibles`;
  return `${updated}, ${unavailable}, ${counts.failed} con error`;
}
