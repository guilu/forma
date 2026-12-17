import type { ShoppingBudget } from '../api/shopping';
import { Icon } from '../components/Icon';
import { euro } from '../format/measures';
import { ALL_CATEGORIES, type CategorySummary } from './shoppingCategories';
import { formatGeneratedAt } from './shoppingDisplay';
import styles from './ShoppingSummary.module.css';

interface ShoppingSummaryProps {
  readonly budget: ShoppingBudget;
  readonly generatedAt: string | null;
  /** Artículos por comprar (sin los cubiertos por la despensa). */
  readonly productCount: number;
  readonly checkedCount: number;
  readonly pantryCoveredCount: number;
  readonly servings: number;
  readonly categories: readonly CategorySummary[];
  readonly selectedCategory: string;
  readonly onSelectCategory: (category: string) => void;
}

/**
 * Resumen de la lista para el panel lateral: total de la semana, cuánto llevas
 * comprado, las cifras de la lista y el reparto por categoría, que hace también
 * de filtro de la lista. Pinta lo que devuelve la API; lo único que suma son los
 * costes por línea que ya trae cada artículo (ADR-006).
 */
export function ShoppingSummary({
  budget,
  generatedAt,
  productCount,
  checkedCount,
  pantryCoveredCount,
  servings,
  categories,
  selectedCategory,
  onSelectCategory,
}: ShoppingSummaryProps) {
  const progress = productCount === 0 ? 0 : Math.round((checkedCount / productCount) * 100);

  return (
    <>
      <section className={styles.card} aria-labelledby="shopping-total-heading">
        <div className={styles.totalBlock}>
          <h2 id="shopping-total-heading" className={styles.label}>
            Compra de esta semana
          </h2>
          <span className={styles.total}>{euro(budget.weeklyEur)}</span>
          <span className={budget.overThreshold ? styles.monthlyWarning : styles.monthly}>
            ~{euro(budget.monthlyEur)} al mes
            {budget.overThreshold &&
              ` · supera ${euro(budget.weeklyThresholdEur ?? 120)} a la semana`}
          </span>
          {generatedAt && (
            <span className={styles.dates}>Generada {formatGeneratedAt(generatedAt)}</span>
          )}
        </div>

        <div className={styles.progress}>
          <div className={styles.progressLabel}>
            <span>
              {checkedCount} de {productCount} comprados
            </span>
          </div>
          <div
            className={styles.progressTrack}
            role="progressbar"
            aria-label="Artículos comprados"
            aria-valuemin={0}
            aria-valuemax={productCount}
            aria-valuenow={checkedCount}
          >
            <div className={styles.progressFill} style={{ width: `${progress}%` }} />
          </div>
        </div>

        <dl className={styles.stats}>
          <div className={styles.stat}>
            <dt className={styles.statLabel}>Productos</dt>
            <dd className={styles.statValue}>{productCount}</dd>
            {pantryCoveredCount > 0 && (
              <dd className={styles.statNote}>{pantryCoveredCount} en despensa</dd>
            )}
          </div>
          <div className={styles.stat}>
            <dt className={styles.statLabel}>Porciones</dt>
            <dd className={styles.statValue}>{servings}</dd>
            <dd className={styles.statNote}>para 7 días</dd>
          </div>
          {budget.weeklyConsumptionEur != null && (
            <div className={styles.stat}>
              <dt className={styles.statLabel}>Lo que comes</dt>
              <dd className={styles.statValue}>{euro(budget.weeklyConsumptionEur)}</dd>
              {(budget.consumptionOmittedItems ?? 0) > 0 && (
                <dd className={styles.statNote}>{budget.consumptionOmittedItems} sin dato</dd>
              )}
            </div>
          )}
        </dl>
      </section>

      {categories.length > 0 && (
        <section className={styles.card} aria-labelledby="shopping-categories-heading">
          <h2 id="shopping-categories-heading" className={styles.label}>
            Por categoría
          </h2>
          <CategoryBar categories={categories} />
          <div className={styles.categoryList} role="tablist" aria-label="Categorías">
            <CategoryTab
              label="Todas"
              count={productCount}
              selected={selectedCategory === ALL_CATEGORIES}
              onSelect={() => onSelectCategory(ALL_CATEGORIES)}
            />
            {categories.map((category) => (
              <CategoryTab
                key={category.key}
                categoryKey={category.key}
                label={category.label}
                count={category.count}
                costEur={category.costEur}
                selected={selectedCategory === category.key}
                onSelect={() => onSelectCategory(category.key)}
              />
            ))}
          </div>
        </section>
      )}
    </>
  );
}

interface ShoppingMobileSheetProps {
  readonly budget: ShoppingBudget;
  readonly productCount: number;
  readonly checkedCount: number;
  readonly categories: readonly CategorySummary[];
  /** Comidas del plan que la lista no cubre; sin ellas no sale el acceso al aviso. */
  readonly uncoveredCount: number;
  /** Existencias de la despensa; `undefined` mientras cargan. */
  readonly pantryCount: number | undefined;
  readonly onAdd: () => void;
  readonly addDisabled: boolean;
}

/**
 * Hoja fija al pie en móvil y tablet, donde el panel lateral queda detrás de la lista:
 * total, comprados y estimación mensual, el reparto del gasto por categoría y accesos
 * directos al aviso de lo que no cubre la lista y a la despensa.
 */
export function ShoppingMobileSheet({
  budget,
  productCount,
  checkedCount,
  categories,
  uncoveredCount,
  pantryCount,
  onAdd,
  addDisabled,
}: ShoppingMobileSheetProps) {
  return (
    <section className={styles.sheet} aria-label="Resumen rápido">
      <span className={styles.sheetHandle} aria-hidden="true" />
      <div className={styles.sheetTop}>
        <div className={styles.sheetText}>
          <span className={styles.sheetTotal}>{euro(budget.weeklyEur)}</span>
          <span className={styles.sheetMeta}>
            {productCount} productos · {checkedCount} comprados · ~{euro(budget.monthlyEur)}/mes
          </span>
        </div>
        <button
          type="button"
          className={styles.sheetAdd}
          aria-label="Nuevo artículo"
          disabled={addDisabled}
          onClick={onAdd}
        >
          <Icon name="plus" size={22} />
        </button>
      </div>
      <CategoryBar categories={categories} />
      <div className={styles.sheetLinks}>
        {uncoveredCount > 0 && (
          <a href="#shopping-uncovered-heading" className={styles.sheetLinkWarning}>
            <Icon name="alertTriangle" size={14} />
            {uncoveredCount} sin cubrir
          </a>
        )}
        <a href="#shopping-pantry-heading" className={styles.sheetLink}>
          <Icon name="inbox" size={14} />
          Despensa{pantryCount === undefined ? '' : ` · ${pantryCount}`}
        </a>
      </div>
    </section>
  );
}

/** Barra apilada con el peso de cada categoría en el gasto; nada si no hay precios. */
function CategoryBar({ categories }: { readonly categories: readonly CategorySummary[] }) {
  const total = categories.reduce((sum, category) => sum + category.costEur, 0);
  if (total <= 0) {
    return null;
  }
  return (
    <div className={styles.bar} role="img" aria-label={barLabel(categories)}>
      {categories
        .filter((category) => category.costEur > 0)
        .map((category) => (
          <span
            key={category.key}
            className={styles.barSegment}
            data-category={category.key}
            style={{ width: `${(category.costEur / total) * 100}%` }}
          />
        ))}
    </div>
  );
}

function CategoryTab({
  categoryKey,
  label,
  count,
  costEur,
  selected,
  onSelect,
}: {
  readonly categoryKey?: string;
  readonly label: string;
  readonly count: number;
  readonly costEur?: number;
  readonly selected: boolean;
  readonly onSelect: () => void;
}) {
  return (
    <button
      type="button"
      role="tab"
      aria-selected={selected}
      aria-label={`${label} (${count})`}
      className={selected ? styles.categorySelected : styles.category}
      onClick={onSelect}
    >
      <span className={styles.swatch} data-category={categoryKey ?? 'ALL'} aria-hidden="true" />
      <span className={styles.categoryName}>{label}</span>
      <span className={styles.categoryCount}>{count}</span>
      <span className={styles.categoryCost}>{costEur === undefined ? '' : euro(costEur)}</span>
    </button>
  );
}

function barLabel(categories: readonly CategorySummary[]): string {
  return `Gasto por categoría: ${categories
    .filter((category) => category.costEur > 0)
    .map((category) => `${category.label} ${euro(category.costEur)}`)
    .join(', ')}`;
}
