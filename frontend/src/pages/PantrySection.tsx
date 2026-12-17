import { useEffect, useState, type FormEvent } from 'react';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { ErrorState } from '../components/ErrorState';
import { SelectField, TextField } from '../components/FormField';
import { Icon } from '../components/Icon';
import { IconButton } from '../components/IconButton';
import { LoadingState } from '../components/LoadingState';
import { Modal } from '../components/Modal';
import { useNotify } from '../components/NotificationProvider';
import { ApiRequestError } from '../api/client';
import { listFoods, type CatalogFood } from '../api/foods';
import {
  deletePantryItem,
  listPantryItems,
  upsertPantryItem,
  type PantryItem,
} from '../api/shopping';
import {
  formatPantryConsumptionSource,
  formatPantryExpiry,
  formatPantrySubtitle,
  formatPlanGrams,
} from './shoppingDisplay';
import styles from './PantrySection.module.css';

type LoadState =
  | { readonly status: 'loading' }
  | { readonly status: 'error' }
  | { readonly status: 'ready'; readonly items: readonly PantryItem[] };

interface PantrySectionProps {
  /** Incrementado al regenerar la lista para recargar los sobrantes recalculados. */
  readonly refreshKey: number;
  /** Avisa de cuántas existencias hay cada vez que se cargan, para la hoja inferior del móvil. */
  readonly onCountChange?: (count: number) => void;
}

const LOAD_ERROR = 'No se pudo cargar tu despensa. Inténtalo de nuevo más tarde.';
const SAVE_ERROR = 'No se pudo guardar la existencia. Inténtalo de nuevo.';
const DELETE_ERROR = 'No se pudo eliminar la existencia. Inténtalo de nuevo.';

/**
 * Panel de despensa en la pantalla de Compra (#307): muestra las existencias actuales
 * (automáticas de sobrantes y manuales) y permite añadir, ajustar o borrar existencias.
 */
export function PantrySection({ refreshKey, onCountChange }: PantrySectionProps) {
  const notify = useNotify();
  const [state, setState] = useState<LoadState>({ status: 'loading' });
  const [reloadToken, setReloadToken] = useState(0);
  const [actionError, setActionError] = useState<string | undefined>(undefined);
  const [pendingFoodId, setPendingFoodId] = useState<string | undefined>(undefined);
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<PantryItem | undefined>(undefined);

  useEffect(() => {
    let active = true;
    setState((current) => (current.status === 'ready' ? current : { status: 'loading' }));
    listPantryItems()
      .then((items) => {
        if (active) {
          setState({ status: 'ready', items });
        }
      })
      .catch(() => {
        if (active) {
          setState({ status: 'error' });
        }
      });
    return () => {
      active = false;
    };
  }, [refreshKey, reloadToken]);

  const readyCount = state.status === 'ready' ? state.items.length : undefined;
  useEffect(() => {
    if (readyCount !== undefined) {
      onCountChange?.(readyCount);
    }
  }, [readyCount, onCountChange]);

  const reload = () => setReloadToken((token) => token + 1);

  async function handleDelete(item: PantryItem) {
    setActionError(undefined);
    setPendingFoodId(item.foodId);
    try {
      await deletePantryItem(item.foodId);
      reload();
      notify.success('Existencia eliminada de la despensa.');
    } catch (error) {
      setActionError(error instanceof ApiRequestError ? error.message : DELETE_ERROR);
    } finally {
      setPendingFoodId(undefined);
    }
  }

  const countLabel =
    state.status === 'ready'
      ? state.items.length === 1
        ? '1 alimento'
        : `${state.items.length} alimentos`
      : null;

  return (
    <Card className={styles.card}>
      <section aria-labelledby="shopping-pantry-heading" className={styles.section}>
        <div className={styles.header}>
          <div className={styles.headerText}>
            <div className={styles.titleRow}>
              <Icon name="inbox" size={18} className={styles.titleIcon} />
              <h2 id="shopping-pantry-heading" className={styles.heading}>
                Despensa
              </h2>
              {countLabel && <span className={styles.count}>{countLabel}</span>}
            </div>
            <p className={styles.subtitle}>
              {formatPantrySubtitle(state.status === 'ready' ? state.items : [])}
            </p>
          </div>
          <Button
            variant="soft"
            onClick={() => {
              setActionError(undefined);
              setAdding(true);
            }}
          >
            Añadir existencia
          </Button>
        </div>

        {actionError && (
          <p className={styles.actionError} role="alert">
            {actionError}
          </p>
        )}

        {state.status === 'loading' && <LoadingState message="Cargando tu despensa…" />}
        {state.status === 'error' && <ErrorState message={LOAD_ERROR} onRetry={reload} />}
        {state.status === 'ready' && state.items.length === 0 && (
          <p className={styles.empty}>
            Tu despensa está vacía. Marca artículos como comprados para que el sobrante pase a la
            semana siguiente, o añade existencias manualmente.
          </p>
        )}
        {state.status === 'ready' && state.items.length > 0 && (
          <ul className={styles.list}>
            {state.items.map((item) => {
              const rowClass = item.expired
                ? styles.rowExpired
                : item.expiringSoon
                  ? styles.rowExpiringSoon
                  : styles.row;
              const expiryStatus = item.expired
                ? 'expired'
                : item.expiringSoon
                  ? 'expiring-soon'
                  : undefined;
              const metaClass = item.expired
                ? styles.metaDanger
                : item.expiringSoon
                  ? styles.metaWarning
                  : styles.meta;
              const consumptionLabel =
                item.source === 'AUTO'
                  ? formatPantryConsumptionSource(item.consumptionSource)
                  : null;
              return (
                <li key={item.id} className={rowClass} data-expiry-status={expiryStatus}>
                  <div className={styles.rowInfo}>
                    <div className={styles.rowTitle}>
                      <span className={styles.foodName}>{item.foodName}</span>
                      <Badge tone="neutral" className={styles.compactBadge}>
                        {item.source === 'AUTO' ? 'Automático' : 'Manual'}
                      </Badge>
                      {item.expired && (
                        <Badge tone="danger" className={styles.compactBadge}>
                          Caducado
                        </Badge>
                      )}
                      {!item.expired && item.expiringSoon && (
                        <Badge tone="warning" className={styles.compactBadge}>
                          Caduca pronto
                        </Badge>
                      )}
                    </div>
                    <div className={styles.metaRow}>
                      <span className={metaClass}>{formatPantryExpiry(item)}</span>
                      {consumptionLabel && (
                        <span className={styles.meta}>· Descontado {consumptionLabel}</span>
                      )}
                    </div>
                  </div>
                  <div className={styles.rowRight}>
                    <span className={styles.grams}>{formatPlanGrams(item.grams)}</span>
                    <div className={styles.rowActions}>
                      <IconButton
                        variant="soft"
                        size="sm"
                        label={`Editar existencias de ${item.foodName}`}
                        disabled={pendingFoodId === item.foodId}
                        onClick={() => {
                          setActionError(undefined);
                          setEditing(item);
                        }}
                      >
                        <Icon name="edit" size={16} />
                      </IconButton>
                      {item.expired ? (
                        <Button
                          variant="soft"
                          tone="danger"
                          className={styles.removeExpiredButton}
                          aria-label={`Quitar ${item.foodName} de la despensa`}
                          disabled={pendingFoodId === item.foodId}
                          onClick={() => void handleDelete(item)}
                        >
                          <Icon name="trash" size={14} />
                          Quitar
                        </Button>
                      ) : (
                        <IconButton
                          variant="soft"
                          tone="danger"
                          size="sm"
                          label={`Quitar ${item.foodName} de la despensa`}
                          disabled={pendingFoodId === item.foodId}
                          onClick={() => void handleDelete(item)}
                        >
                          <Icon name="trash" size={16} />
                        </IconButton>
                      )}
                    </div>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      {(adding || editing) && (
        <PantryEntryModal
          editing={editing}
          onClose={() => {
            setAdding(false);
            setEditing(undefined);
          }}
          onSaved={() => {
            setAdding(false);
            setEditing(undefined);
            reload();
            notify.success('Despensa actualizada.');
          }}
        />
      )}
    </Card>
  );
}

function shelfLifeHint(food: CatalogFood | undefined): string {
  if (!food) {
    return '';
  }
  if (food.nonPerishable) {
    return 'No caduca: lo sobrante se arrastrará hasta agotarse.';
  }
  if (food.shelfLifeDays != null && food.shelfLifeDays > 0) {
    return `Caduca en ${food.shelfLifeDays} días desde hoy.`;
  }
  return 'Sin duración configurada: se descontará esta semana, pero no se arrastrará automáticamente.';
}

function PantryEntryModal({
  editing,
  onClose,
  onSaved,
}: {
  readonly editing?: PantryItem;
  readonly onClose: () => void;
  readonly onSaved: () => void;
}) {
  const [foods, setFoods] = useState<readonly CatalogFood[]>([]);
  const [foodsLoading, setFoodsLoading] = useState(editing === undefined);
  const [foodsError, setFoodsError] = useState(false);
  const [foodId, setFoodId] = useState(editing?.foodId ?? '');
  const [grams, setGrams] = useState(editing ? String(editing.grams) : '');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | undefined>(undefined);

  useEffect(() => {
    if (editing !== undefined) return;
    let active = true;
    setFoodsLoading(true);
    setFoodsError(false);
    listFoods()
      .then((catalog) => {
        if (!active) return;
        const sorted = [...catalog].sort((a, b) => a.name.localeCompare(b.name, 'es'));
        setFoods(sorted);
        if (sorted.length > 0) {
          setFoodId((current) => current || sorted[0].id);
        }
        setFoodsLoading(false);
      })
      .catch(() => {
        if (active) {
          setFoodsError(true);
          setFoodsLoading(false);
        }
      });
    return () => {
      active = false;
    };
  }, [editing]);

  const selectedFood = foods.find((candidate) => candidate.id === foodId);

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (saving) return;
    const parsedGrams = Number(grams);
    if (!foodId || !Number.isFinite(parsedGrams) || parsedGrams <= 0) {
      setError('Indica una cantidad válida en gramos mayor que cero.');
      return;
    }
    setSaving(true);
    setError(undefined);
    try {
      await upsertPantryItem(foodId, parsedGrams);
      onSaved();
    } catch (caught) {
      setError(caught instanceof ApiRequestError ? caught.message : SAVE_ERROR);
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal
      title={editing ? `Ajustar ${editing.foodName}` : 'Añadir existencia a la despensa'}
      onClose={onClose}
    >
      {foodsLoading ? (
        <LoadingState message="Cargando alimentos…" />
      ) : foodsError ? (
        <ErrorState message="No se pudo cargar el catálogo de alimentos." />
      ) : (
        <form className={styles.modalForm} onSubmit={handleSubmit} aria-busy={saving || undefined}>
          {error && (
            <p className={styles.actionError} role="alert">
              {error}
            </p>
          )}
          {editing ? (
            <p className={styles.modalFoodName}>{editing.foodName}</p>
          ) : (
            <div>
              <SelectField
                id="pantry-food-id"
                label="Alimento"
                value={foodId}
                disabled={saving}
                onChange={(event) => setFoodId(event.target.value)}
              >
                {foods.map((food) => (
                  <option key={food.id} value={food.id}>
                    {food.name}
                  </option>
                ))}
              </SelectField>
              {selectedFood && <p className={styles.hint}>{shelfLifeHint(selectedFood)}</p>}
            </div>
          )}
          <TextField
            id="pantry-grams"
            label="Gramos disponibles"
            type="number"
            min="1"
            step="0.1"
            suffix="g"
            placeholder="Ej. 600"
            required
            value={grams}
            disabled={saving}
            onChange={(event) => setGrams(event.target.value)}
          />
          <div className={styles.modalActions}>
            <Button variant="secondary" type="button" onClick={onClose} disabled={saving}>
              Cancelar
            </Button>
            <Button variant="accent" type="submit" loading={saving}>
              Guardar
            </Button>
          </div>
        </form>
      )}
    </Modal>
  );
}
