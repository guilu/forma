import type { ShoppingBudget } from '../api/shopping';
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
  const categoriesCost = categories.reduce((sum, category) => sum + category.costEur, 0);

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
          {categoriesCost > 0 && (
            <div className={styles.bar} role="img" aria-label={barLabel(categories)}>
              {categories
                .filter((category) => category.costEur > 0)
                .map((category) => (
                  <span
                    key={category.key}
                    className={styles.barSegment}
                    data-category={category.key}
                    style={{ width: `${(category.costEur / categoriesCost) * 100}%` }}
                  />
                ))}
            </div>
          )}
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
