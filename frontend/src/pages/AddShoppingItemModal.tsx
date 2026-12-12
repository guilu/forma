import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Chip } from '../components/Chip';
import { ErrorState } from '../components/ErrorState';
import { SelectField, TextField } from '../components/FormField';
import { LoadingState } from '../components/LoadingState';
import { Modal } from '../components/Modal';
import { ApiRequestError } from '../api/client';
import { listFoods, type CatalogFood } from '../api/foods';
import { addManualShoppingItem, type ShoppingList } from '../api/shopping';
import { listStoreProducts, type StoreProduct } from '../api/storeProducts';
import { euro } from '../format/measures';
import styles from './AddShoppingItemModal.module.css';

type Mode = 'catalog' | 'text';

type CatalogOption =
  | {
      readonly kind: 'storeProduct';
      readonly key: string;
      readonly id: string;
      readonly name: string;
      readonly meta: string;
      readonly priceEur?: number;
      readonly available: boolean;
      readonly searchText: string;
    }
  | {
      readonly kind: 'food';
      readonly key: string;
      readonly id: string;
      readonly name: string;
      readonly meta: string;
      readonly available: true;
      readonly searchText: string;
    };

export interface AddManualPrefill {
  readonly uncoveredText: string;
  readonly suggestedName: string;
  readonly suggestedQuantity: number;
}

interface AddShoppingItemModalProps {
  readonly prefill?: AddManualPrefill;
  readonly onClose: () => void;
  readonly onAdded: (list: ShoppingList) => void;
}

const SAVE_ERROR = 'No se pudo añadir el artículo a la lista. Inténtalo de nuevo.';
const MAX_RESULTS = 40;

const UNIT_OPTIONS: ReadonlyArray<readonly [string, string]> = [
  ['UD', 'Unidades'],
  ['PAQUETE', 'Paquetes'],
  ['KG', 'kg'],
  ['G', 'g'],
  ['L', 'L'],
];

function normalizeSearch(value: string): string {
  return value
    .trim()
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '');
}

function buildCatalogOptions(
  storeProducts: readonly StoreProduct[],
  foods: readonly CatalogFood[],
): readonly CatalogOption[] {
  const storeOptions: CatalogOption[] = [...storeProducts]
    .sort((a, b) => {
      const availDiff = Number(b.available !== false) - Number(a.available !== false);
      if (availDiff !== 0) return availDiff;
      return a.name.localeCompare(b.name, 'es');
    })
    .map((product) => ({
      kind: 'storeProduct',
      key: `sp:${product.id}`,
      id: product.id,
      name: product.name,
      meta: [product.packageSize, 'Tienda'].filter(Boolean).join(' · '),
      priceEur: product.priceEur,
      available: product.available !== false,
      searchText: normalizeSearch(`${product.name} ${product.packageSize ?? ''} ${product.id}`),
    }));

  const foodOptions: CatalogOption[] = [...foods]
    .sort((a, b) => a.name.localeCompare(b.name, 'es'))
    .map((food) => ({
      kind: 'food',
      key: `food:${food.id}`,
      id: food.id,
      name: food.name,
      meta: 'Alimento del catálogo',
      available: true,
      searchText: normalizeSearch(`${food.name} ${food.id}`),
    }));

  return [...storeOptions, ...foodOptions];
}

/**
 * Modal para añadir un artículo manual a la lista activa (#324): permite buscar en el catálogo
 * (productos de tienda y alimentos) o escribir texto libre, y acepta pre-relleno desde el aviso de
 * comidas no cubiertas (#305).
 */
export function AddShoppingItemModal({ prefill, onClose, onAdded }: AddShoppingItemModalProps) {
  const [mode, setMode] = useState<Mode>(prefill ? 'text' : 'catalog');
  const [storeProducts, setStoreProducts] = useState<readonly StoreProduct[]>([]);
  const [foods, setFoods] = useState<readonly CatalogFood[]>([]);
  const [catalogLoading, setCatalogLoading] = useState(true);
  const [catalogError, setCatalogError] = useState(false);

  const [search, setSearch] = useState(prefill?.suggestedName ?? '');
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [freeName, setFreeName] = useState(prefill?.suggestedName ?? '');
  const [quantity, setQuantity] = useState(String(prefill?.suggestedQuantity ?? 1));
  const [unit, setUnit] = useState('UD');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | undefined>(undefined);

  useEffect(() => {
    let active = true;
    setCatalogLoading(true);
    setCatalogError(false);
    void Promise.all([listStoreProducts().catch(() => null), listFoods().catch(() => null)]).then(
      ([loadedProducts, loadedFoods]) => {
        if (!active) return;
        if (loadedProducts === null && loadedFoods === null) {
          setCatalogError(true);
        } else {
          setStoreProducts(loadedProducts ?? []);
          setFoods(loadedFoods ?? []);
        }
        setCatalogLoading(false);
      },
    );
    return () => {
      active = false;
    };
  }, []);

  const allOptions = useMemo(
    () => buildCatalogOptions(storeProducts, foods),
    [storeProducts, foods],
  );

  const filteredOptions = useMemo(() => {
    const query = normalizeSearch(search);
    const matching = query
      ? allOptions.filter((option) => option.searchText.includes(query))
      : allOptions;
    return matching.slice(0, MAX_RESULTS);
  }, [allOptions, search]);

  const selectedOption = useMemo(
    () => allOptions.find((option) => option.key === selectedKey) ?? null,
    [allOptions, selectedKey],
  );

  function switchToFreeTextWithQuery() {
    const trimmed = search.trim();
    if (trimmed) {
      setFreeName(trimmed);
    }
    setError(undefined);
    setMode('text');
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;

    const parsedQuantity = Number(quantity);
    if (!Number.isInteger(parsedQuantity) || parsedQuantity < 1) {
      setError('Indica una cantidad entera mayor o igual que 1.');
      return;
    }

    if (mode === 'catalog' && !selectedOption) {
      setError('Elige un producto o alimento del catálogo, o cambia a texto libre.');
      return;
    }

    const trimmedName = freeName.trim();
    if (mode === 'text' && !trimmedName) {
      setError('Escribe el nombre del artículo.');
      return;
    }

    setError(undefined);
    setSaving(true);
    try {
      const updated = await addManualShoppingItem({
        ...(mode === 'catalog' && selectedOption?.kind === 'storeProduct'
          ? { storeProductId: selectedOption.id }
          : {}),
        ...(mode === 'catalog' && selectedOption?.kind === 'food'
          ? { foodId: selectedOption.id }
          : {}),
        ...(mode === 'text' ? { name: trimmedName } : {}),
        quantity: parsedQuantity,
        unit,
        ...(prefill ? { uncoveredText: prefill.uncoveredText } : {}),
      });
      onAdded(updated);
    } catch (caught) {
      setError(caught instanceof ApiRequestError ? caught.message : SAVE_ERROR);
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal title="Añadir artículo" onClose={onClose}>
      <form
        className={styles.form}
        onSubmit={handleSubmit}
        noValidate
        aria-busy={saving || undefined}
      >
        {prefill && (
          <p className={styles.prefillHint}>
            Para: <strong>{prefill.uncoveredText}</strong>
          </p>
        )}

        <div className={styles.modeTabs} role="tablist" aria-label="Tipo de artículo">
          <Chip
            semantics="tab"
            size="sm"
            selected={mode === 'catalog'}
            disabled={saving}
            onClick={() => {
              setError(undefined);
              setMode('catalog');
            }}
          >
            Catálogo
          </Chip>
          <Chip
            semantics="tab"
            size="sm"
            selected={mode === 'text'}
            disabled={saving}
            onClick={() => {
              setError(undefined);
              setMode('text');
            }}
          >
            Texto libre
          </Chip>
        </div>

        {mode === 'catalog' ? (
          <div className={styles.catalogSection}>
            <TextField
              id="manual-catalog-search"
              label="Buscar producto o alimento"
              type="search"
              placeholder="Ej. café, plátano, aceite…"
              value={search}
              disabled={saving}
              onChange={(event) => setSearch(event.target.value)}
            />

            {catalogLoading ? (
              <LoadingState message="Cargando catálogo…" />
            ) : catalogError ? (
              <ErrorState message="No se pudo cargar el catálogo. Puedes añadirlo como texto libre." />
            ) : filteredOptions.length === 0 ? (
              <div className={styles.emptyResults}>
                <p className={styles.emptyText}>No hay coincidencias en el catálogo.</p>
                {search.trim() && (
                  <Button
                    variant="soft"
                    type="button"
                    disabled={saving}
                    onClick={switchToFreeTextWithQuery}
                  >
                    Usar «{search.trim()}» como texto libre
                  </Button>
                )}
              </div>
            ) : (
              <div
                className={styles.resultsList}
                role="listbox"
                aria-label="Resultados del catálogo"
              >
                {filteredOptions.map((option) => {
                  const isSelected = option.key === selectedKey;
                  return (
                    <button
                      key={option.key}
                      type="button"
                      role="option"
                      aria-selected={isSelected}
                      disabled={saving}
                      className={isSelected ? styles.resultRowSelected : styles.resultRow}
                      onClick={() => {
                        setError(undefined);
                        setSelectedKey(option.key);
                      }}
                    >
                      <span className={styles.resultMain}>
                        <span className={styles.resultName}>{option.name}</span>
                        <span className={styles.resultMeta}>{option.meta}</span>
                      </span>
                      <span className={styles.resultRight}>
                        {!option.available && (
                          <Badge tone="danger" className={styles.resultBadge}>
                            No disponible
                          </Badge>
                        )}
                        {option.kind === 'storeProduct' && option.priceEur != null && (
                          <span className={styles.resultPrice}>{euro(option.priceEur)}</span>
                        )}
                      </span>
                    </button>
                  );
                })}
              </div>
            )}

            {selectedOption && (
              <p className={styles.selectionHint}>
                Seleccionado: <strong>{selectedOption.name}</strong>
                {selectedOption.kind === 'storeProduct' && selectedOption.priceEur != null
                  ? ` (${euro(selectedOption.priceEur)}/ud · suma a la compra de esta semana)`
                  : ' (el precio se calcula si tiene producto en tienda)'}
              </p>
            )}
          </div>
        ) : (
          <div className={styles.textSection}>
            <TextField
              id="manual-free-name"
              label="Artículo"
              type="text"
              placeholder="Ej. Papel de cocina, fruta, detergente…"
              maxLength={200}
              required
              value={freeName}
              disabled={saving}
              onChange={(event) => setFreeName(event.target.value)}
            />
            <p className={styles.hint}>
              Sin precio: aparece en tu lista sin sumar al presupuesto semanal.
            </p>
          </div>
        )}

        <div className={styles.quantityRow}>
          <TextField
            id="manual-item-quantity"
            label={mode === 'catalog' ? 'Cantidad (envases)' : 'Cantidad'}
            type="number"
            min="1"
            step="1"
            required
            value={quantity}
            disabled={saving}
            onChange={(event) => setQuantity(event.target.value)}
          />
          <SelectField
            id="manual-item-unit"
            label="Unidad"
            value={unit}
            disabled={saving}
            onChange={(event) => setUnit(event.target.value)}
          >
            {UNIT_OPTIONS.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </SelectField>
        </div>

        {error && (
          <p className={styles.error} role="alert">
            {error}
          </p>
        )}

        <div className={styles.actions}>
          <Button variant="secondary" type="button" disabled={saving} onClick={onClose}>
            Cancelar
          </Button>
          <Button variant="accent" type="submit" loading={saving}>
            Añadir a la lista
          </Button>
        </div>
      </form>
    </Modal>
  );
}
