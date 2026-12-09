import { useState, type FormEvent } from 'react';
import { Button } from '../../components/Button';
import { Icon } from '../../components/Icon';
import { SelectField, TextField } from '../../components/FormField';
import { useNotify } from '../../components/NotificationProvider';
import { ApiRequestError } from '../../api/client';
import type { CatalogFood } from '../../api/foods';
import {
  createStoreProduct,
  fetchLinkImage,
  updateStoreProduct,
  type ShoppingCategory,
  type StoreProduct,
} from '../../api/storeProducts';
import { SHOPPING_CATEGORY_LABELS, SHOPPING_CATEGORY_OPTIONS } from './storeDisplay';
import { useStores } from './useStores';
import type { Store } from '../../api/stores';
import styles from './FoodForm.module.css';

/**
 * The chains to offer, with the product's own always among them.
 *
 * <p>The list is a request: empty while in flight, empty if it failed, and one
 * short if the chain was retired. A select that cannot show its own value would
 * display another and save that instead — moving a product to a different shop
 * nobody asked to move it to.
 */
function optionsFor(chains: readonly Store[], current: string): readonly Store[] {
  if (current === '' || chains.some((chain) => chain.id === current)) {
    return chains;
  }
  return [...chains, { id: current, name: current, sortOrder: 0, enabled: true }];
}

/**
 * Create/edit form for a store catalog product (FOR-191).
 *
 * <p>The price is the price of the package named beside it, not a weekly cost:
 * what a person spends on a product in a week depends on their plan and belongs
 * to their list, not to the catalog everyone shares.
 *
 * <p>The linked food is a select over the food catalog rather than a free-text
 * id — it is a foreign key, and a typo would be refused by the database with an
 * error nobody can act on. "Sin enlazar" is a legitimate choice: a product with
 * no nutritional counterpart is still buyable.
 *
 * <p>The id is only editable while creating, like the food form: it is the
 * catalog's stable handle and an edit would rename a row out from under whatever
 * points at it.
 */
interface StoreProductFormProps {
  /** Absent when creating. */
  readonly product?: StoreProduct;
  /**
   * Initial values for a NEW product, e.g. one picked off a store's catalogue.
   * Distinct from `product`: this still creates, so the id stays editable and
   * the save is a POST — a draft is not a row yet.
   */
  readonly draft?: StoreProduct;
  /** The food catalog, for the link select. */
  readonly foods: readonly CatalogFood[];
  readonly onCancel: () => void;
  readonly onSaved: () => void;
}

const KNOWN_PACKAGE_UNITS = ['G', 'KG', 'L', 'UD'] as const;

function normalizePackageUnit(unit: string | undefined): string {
  const trimmed = unit?.trim().toUpperCase() ?? '';
  if (trimmed === 'UDS' || trimmed === 'UNIDAD' || trimmed === 'UNIDADES') {
    return 'UD';
  }
  return trimmed;
}

export function StoreProductForm({
  product,
  draft,
  foods,
  onCancel,
  onSaved,
}: StoreProductFormProps) {
  const notify = useNotify();
  const creating = product === undefined;
  // The row being edited when there is one, the draft when creating from an
  // import, and empty when creating from scratch.
  const initial = product ?? draft;
  const [id, setId] = useState(initial?.id ?? '');
  const stores = useStores();
  // Not defaulted to a chain this bundle happens to know: the first the backend
  // serves is the one it puts first, and MERCADONA being that one is its
  // decision rather than ours.
  const [store, setStore] = useState<string>(initial?.store ?? '');
  const [name, setName] = useState(initial?.name ?? '');
  const [foodId, setFoodId] = useState(initial?.foodId ?? '');
  const [packageSize, setPackageSize] = useState(initial?.packageSize ?? '');
  const [packageAmount, setPackageAmount] = useState(
    initial?.packageAmount === undefined ? '' : String(initial.packageAmount),
  );
  const [packageUnit, setPackageUnit] = useState(normalizePackageUnit(initial?.packageUnit));
  const [priceEur, setPriceEur] = useState(
    initial?.priceEur === undefined ? '' : String(initial.priceEur),
  );
  const [url, setUrl] = useState(initial?.url ?? '');
  const [category, setCategory] = useState<ShoppingCategory>(initial?.category ?? 'OTROS');
  const [notes, setNotes] = useState(initial?.notes ?? '');
  const [imageUrl, setImageUrl] = useState(initial?.imageUrl ?? '');
  const [imageState, setImageState] = useState<'idle' | 'reading' | 'none'>('idle');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | undefined>(undefined);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (pending) return;
    const hasAmount = packageAmount.trim() !== '';
    const hasUnit = packageUnit.trim() !== '';
    if (hasAmount !== hasUnit) {
      setError('Indica tanto la cantidad como la unidad del envase, o deja ambos vacíos.');
      return;
    }
    setPending(true);
    setError(undefined);
    // A blank optional stays absent rather than becoming an empty string or a
    // zero: "not priced yet" and "free" are different facts.
    const optionalText = (value: string) => (value.trim() === '' ? undefined : value.trim());
    const payload: StoreProduct = {
      id: id.trim(),
      store,
      name: name.trim(),
      foodId: optionalText(foodId),
      packageSize: optionalText(packageSize),
      packageAmount: hasAmount ? Number(packageAmount) : undefined,
      packageUnit: hasUnit ? normalizePackageUnit(packageUnit) : undefined,
      priceEur: priceEur.trim() === '' ? undefined : Number(priceEur),
      url: optionalText(url),
      category,
      notes: optionalText(notes),
      // Provenance, carried through rather than edited: the form shows neither,
      // and dropping them left every imported product unable to refresh itself
      // and without a photo.
      externalId: initial?.externalId,
      storeCategoryExternalId: initial?.storeCategoryExternalId,
      // Edited when typed by hand, carried through when it came from an import.
      imageUrl: imageUrl.trim() === '' ? undefined : imageUrl.trim(),
    };
    try {
      if (creating) {
        await createStoreProduct(payload);
        notify.success('Producto creado.');
      } else {
        await updateStoreProduct(product.id, payload);
        notify.success('Producto actualizado.');
      }
      onSaved();
    } catch (caught) {
      setError(
        caught instanceof ApiRequestError
          ? caught.message
          : 'No se pudo guardar el producto. Inténtalo de nuevo.',
      );
    } finally {
      setPending(false);
    }
  }

  /**
   * Reads the photo the linked page advertises. Best effort by design: most shops publish an Open
   * Graph image, some publish none, and the field below is there either way.
   */
  async function readImageFromLink() {
    setImageState('reading');
    try {
      const found = await fetchLinkImage(url.trim());
      setImageUrl(found ?? '');
      setImageState(found ? 'idle' : 'none');
    } catch (caught) {
      setImageState('idle');
      setError(
        caught instanceof ApiRequestError
          ? caught.message
          : 'No se pudo leer la imagen de ese enlace.',
      );
    }
  }

  return (
    <form className={styles.form} onSubmit={submit} aria-busy={pending || undefined}>
      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}

      <TextField
        id="product-id"
        label="Identificador"
        value={id}
        required
        // Read-only on edit: it is what a link to this product points at.
        disabled={!creating || pending}
        pattern="[a-z0-9-]+"
        onChange={(event) => setId(event.target.value)}
      />
      <TextField
        id="product-name"
        label="Nombre"
        value={name}
        required
        disabled={pending}
        onChange={(event) => setName(event.target.value)}
      />
      <SelectField
        id="product-store"
        label="Tienda"
        value={store}
        disabled={pending}
        onChange={(event) => setStore(event.target.value)}
      >
        {optionsFor(stores.options, store).map((option) => (
          <option key={option.id} value={option.id}>
            {option.name}
          </option>
        ))}
      </SelectField>
      <SelectField
        id="product-category"
        label="Categoría"
        value={category}
        disabled={pending}
        onChange={(event) => setCategory(event.target.value as ShoppingCategory)}
      >
        {SHOPPING_CATEGORY_OPTIONS.map((option) => (
          <option key={option} value={option}>
            {SHOPPING_CATEGORY_LABELS[option]}
          </option>
        ))}
      </SelectField>
      <SelectField
        id="product-food"
        label="Alimento enlazado"
        value={foodId}
        disabled={pending}
        onChange={(event) => setFoodId(event.target.value)}
      >
        <option value="">Sin enlazar</option>
        {/* A select whose value matches no option renders blank, so a product
            whose food is missing from the list — the catalog request failed, or
            the food was deleted — would read as "Sin enlazar" over a link that
            is still there. The control would be lying about the data. */}
        {foodId !== '' && !foods.some((food) => food.id === foodId) && (
          <option value={foodId}>{foodId} (no está en el catálogo)</option>
        )}
        {foods.map((food) => (
          <option key={food.id} value={food.id}>
            {food.name}
          </option>
        ))}
      </SelectField>

      <div className={styles.macros}>
        <TextField
          id="product-package"
          label="Formato"
          value={packageSize}
          disabled={pending}
          placeholder="500 g"
          onChange={(event) => setPackageSize(event.target.value)}
        />
        <TextField
          id="product-price"
          label="Precio (€)"
          type="number"
          min="0"
          step="0.01"
          value={priceEur}
          disabled={pending}
          onChange={(event) => setPriceEur(event.target.value)}
        />
      </div>
      <div className={styles.macros}>
        <TextField
          id="product-package-amount"
          label="Cantidad envase"
          type="number"
          min="0.001"
          step="0.001"
          value={packageAmount}
          disabled={pending}
          placeholder="0.5"
          onChange={(event) => setPackageAmount(event.target.value)}
        />
        <SelectField
          id="product-package-unit"
          label="Unidad envase"
          value={packageUnit}
          disabled={pending}
          onChange={(event) => setPackageUnit(event.target.value)}
        >
          <option value="">Sin especificar</option>
          {packageUnit !== '' &&
            !KNOWN_PACKAGE_UNITS.includes(packageUnit as (typeof KNOWN_PACKAGE_UNITS)[number]) && (
              <option value={packageUnit}>{packageUnit}</option>
            )}
          <option value="G">Gramos (G)</option>
          <option value="KG">Kilogramos (KG)</option>
          <option value="L">Litros (L)</option>
          <option value="UD">Unidades (UD)</option>
        </SelectField>
      </div>

      <TextField
        id="product-url"
        label="Enlace"
        type="url"
        value={url}
        disabled={pending}
        onChange={(event) => setUrl(event.target.value)}
      />
      <div className={styles.imageRow}>
        <TextField
          id="product-image"
          label="Imagen (URL)"
          type="url"
          value={imageUrl}
          disabled={pending}
          onChange={(event) => {
            setImageUrl(event.target.value);
            setImageState('idle');
          }}
        />
        <Button
          variant="surface"
          className={styles.readImage}
          // Nothing to read without a page to read it from.
          disabled={url.trim() === '' || imageState === 'reading' || pending}
          onClick={readImageFromLink}
        >
          <Icon name="image" size={16} />
          {imageState === 'reading' ? 'Leyendo…' : 'Obtener imagen'}
        </Button>
      </div>
      {imageState === 'none' && (
        <p className={styles.hint}>Esa página no publica ninguna imagen. Puedes pegar una URL.</p>
      )}

      <TextField
        id="product-notes"
        label="Notas"
        value={notes}
        disabled={pending}
        onChange={(event) => setNotes(event.target.value)}
      />

      <div className={styles.actions}>
        <Button variant="secondary" type="button" onClick={onCancel} disabled={pending}>
          Cancelar
        </Button>
        <Button variant="accent" type="submit" loading={pending}>
          Guardar
        </Button>
      </div>
    </form>
  );
}
