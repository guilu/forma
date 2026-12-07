import { useState } from 'react';
import { Button } from '../components/Button';
import { Chip } from '../components/Chip';
import { CategoriesPanel } from './admin/CategoriesPanel';
import { FoodsPanel } from './admin/FoodsPanel';
import { RecipesPanel } from './admin/RecipesPanel';
import { StorePanel } from './admin/StorePanel';
import styles from './AdminPage.module.css';

/**
 * Catalog maintenance (FOR-190, FOR-191), reachable from the account menu by an
 * admin.
 *
 * <p>Three catalogs, three tabs. **Macros** is the food catalog every plan is built
 * from — what a food is worth nutritionally. **Compra** is the store catalog —
 * where that food is bought, in what package and for how much. They are separate
 * tables and separate tabs because they answer different questions and change
 * for different reasons: a price moves weekly, a macro does not.
 *
 * <p>The shopping tab covers every chain rather than one tab per supermarket:
 * the store is a column, so Carrefour will be rows in this same table.
 *
 * <p>**Recetas** is a dish made of catalog foods. Every figure on it is computed:
 * a recipe stores no nutrition, so its macros are the sum over its ingredients of
 * what the food catalog holds, and they move when somebody corrects a food.
 *
 * <p>**Categorías** is the odd one out: it edits and never creates. Which
 * categories exist is fixed by the domain enums and the database's CHECK
 * constraints; only how each one is written and drawn is data.
 *
 * <p>`RequireAdmin` keeps non-admins off the route and the account menu hides
 * the link, but neither is what protects the catalogs: every write here is
 * refused server-side by `@PreAuthorize` without the admin authority. The
 * client-side checks only spare ordinary accounts a screen full of 403s.
 */
const TABS = [
  { key: 'macros', label: 'Macros', action: '+ Alimento' },
  // No add action: the set of categories is closed by the database's own
  // constraints, so this tab renames and re-draws them and nothing else.
  { key: 'categorias', label: 'Categorías', action: undefined },
  { key: 'compra', label: 'Compra', action: '+ Producto' },
  // Recetas are built FROM the food catalog, so they sit after it: a dish cannot
  // exist before the foods it is made of.
  { key: 'recetas', label: 'Recetas', action: '+ Receta' },
] as const;

type TabKey = (typeof TABS)[number]['key'];

export function AdminPage({ embedded = false }: { readonly embedded?: boolean }) {
  const [active, setActive] = useState<TabKey>('macros');
  // The add action lives in the header, beside the title, so it does not push the
  // table a row down on a phone. Only this component knows which tab is open, so
  // it owns the intent and the open panel owns the form.
  const [creating, setCreating] = useState(false);
  const tab = TABS.find((candidate) => candidate.key === active) ?? TABS[0];

  const openPanel = (key: TabKey) => {
    setActive(key);
    // A form opened for one catalog has no meaning in the other.
    setCreating(false);
  };

  return (
    <div className={styles.wrapper}>
      <header className={styles.header}>
        <div className={styles.titles}>
          {embedded ? (
            <h2 className={styles.title}>Administrar</h2>
          ) : (
            <h1 className={styles.title}>Administrar</h1>
          )}
          <p className={styles.subtitle}>Catálogos compartidos por toda la aplicación.</p>
        </div>
        {tab.action && (
          <Button variant="accent" type="button" onClick={() => setCreating(true)}>
            {tab.action}
          </Button>
        )}
      </header>

      <div className={styles.tabs} role="tablist" aria-label="Catálogos">
        {TABS.map((candidate) => (
          <Chip
            key={candidate.key}
            semantics="tab"
            selected={candidate.key === active}
            id={`tab-${candidate.key}`}
            aria-controls={`panel-${candidate.key}`}
            onClick={() => openPanel(candidate.key)}
          >
            {candidate.label}
          </Chip>
        ))}
      </div>

      {/* Only the selected panel is mounted: each owns its own request, and a
          hidden panel that still loads its catalog is a request nobody asked
          for. */}
      <section
        id={`panel-${active}`}
        role="tabpanel"
        aria-labelledby={`tab-${active}`}
        className={styles.panel}
      >
        {active === 'recetas' && (
          <RecipesPanel creating={creating} onCreateClose={() => setCreating(false)} />
        )}
        {active === 'macros' && (
          <FoodsPanel creating={creating} onCreateClose={() => setCreating(false)} />
        )}
        {active === 'compra' && (
          <StorePanel creating={creating} onCreateClose={() => setCreating(false)} />
        )}
        {active === 'categorias' && <CategoriesPanel />}
      </section>
    </div>
  );
}
