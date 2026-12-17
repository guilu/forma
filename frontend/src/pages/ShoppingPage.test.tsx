import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { ShoppingPage } from './ShoppingPage';
import { summarizeCategories, filterItemsByCategory } from './shoppingCategories';
import { formatGeneratedAt, totalServings, unitLabel } from './shoppingDisplay';
import { NotificationProvider } from '../components/NotificationProvider';
import { ApiRequestError } from '../api/client';
import {
  addManualShoppingItem,
  deletePantryItem,
  deleteShoppingItem,
  getShoppingList,
  listPantryItems,
  listShoppingProducts,
  regenerateShoppingList,
  setItemChecked,
  updateItemQuantity,
  updateShoppingProduct,
  upsertPantryItem,
  type PantryItem,
  type ShoppingItem,
  type ShoppingList,
  type ShoppingProduct,
  type ShoppingUncoveredItem,
  type ShoppingUncoveredReason,
} from '../api/shopping';
import { listFoods } from '../api/foods';
import { listStoreProducts } from '../api/storeProducts';
import { axe } from '../test/axe';

/**
 * ShoppingPage calls `useNotify()` (FOR-63), which requires a provider — and its empty state now
 * links to the public plan generator, which requires a router.
 */
function renderPage() {
  return render(
    <MemoryRouter>
      <NotificationProvider>
        <ShoppingPage />
      </NotificationProvider>
    </MemoryRouter>,
  );
}

vi.mock('../api/shopping', () => ({
  getShoppingList: vi.fn(),
  setItemChecked: vi.fn(),
  listShoppingProducts: vi.fn(),
  updateShoppingProduct: vi.fn(),
  regenerateShoppingList: vi.fn(),
  updateItemQuantity: vi.fn(),
  deleteShoppingItem: vi.fn(),
  addManualShoppingItem: vi.fn(),
  listPantryItems: vi.fn().mockResolvedValue([]),
  upsertPantryItem: vi.fn(),
  deletePantryItem: vi.fn(),
}));

vi.mock('../api/foods', () => ({
  listFoods: vi.fn().mockResolvedValue([]),
}));

vi.mock('../api/storeProducts', () => ({
  listStoreProducts: vi.fn().mockResolvedValue([]),
}));

const getListMock = vi.mocked(getShoppingList);
const setCheckedMock = vi.mocked(setItemChecked);
const listProductsMock = vi.mocked(listShoppingProducts);
const updateProductMock = vi.mocked(updateShoppingProduct);
const regenerateListMock = vi.mocked(regenerateShoppingList);
const updateQuantityMock = vi.mocked(updateItemQuantity);
const deleteItemMock = vi.mocked(deleteShoppingItem);
const addManualItemMock = vi.mocked(addManualShoppingItem);
const listPantryMock = vi.mocked(listPantryItems);
const upsertPantryMock = vi.mocked(upsertPantryItem);
const deletePantryMock = vi.mocked(deletePantryItem);
const listFoodsMock = vi.mocked(listFoods);
const listStoreProductsMock = vi.mocked(listStoreProducts);

/**
 * Fixture spans four categories (>= three required by tests.md), one `OTROS`
 * item ("Detergente") and two same-name/different-id products ("Leche
 * entera", `p4`/`p5`) — the FOR-111 regression guard for the old
 * name-matching bug. FOR-117: also spans a unit+servings item (Avena,
 * Pollo), a unit with no servings (Detergente — non-food, `servings: null`)
 * and an unrecognized unit value (`i5`'s `BOLSA`, not in the backend's
 * `ShoppingUnit` enum — tests.md's "unrecognized unit" edge case).
 */
const list: ShoppingList = {
  weekStartDate: '2026-07-06',
  status: 'ACTIVE',
  generatedAt: '2026-07-06T08:00:00Z',
  source: 'PLAN',
  sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
  sourcePlanName: 'Recomposición 12 semanas',
  stale: false,
  items: [
    {
      id: 'i1',
      productId: 'p1',
      productName: 'Avena 1 kg',
      category: 'CEREALES_Y_LEGUMBRES',
      quantity: 2,
      unit: 'KG',
      servings: 4,
      estimatedCostEur: 3.9,
      catalogued: true,
      checked: false,
      // FOR-118: has a provider URL -> the row must render a link-out control.
      productUrl: 'https://tienda.example/avena',
    },
    {
      id: 'i2',
      productId: 'p2',
      productName: 'Pollo 1 kg',
      category: 'PROTEINAS',
      quantity: 3,
      unit: 'KG',
      servings: 6,
      estimatedCostEur: 16.5,
      catalogued: true,
      checked: true,
      // FOR-118: no provider URL -> no link-out control for this row.
      productUrl: null,
    },
    {
      id: 'i3',
      productId: 'p3',
      productName: 'Detergente',
      category: 'OTROS',
      // FOR-118: quantity 1 -> the decrement button must be disabled.
      quantity: 1,
      unit: 'UD',
      servings: null,
      estimatedCostEur: 4.2,
      catalogued: true,
      checked: false,
      productUrl: null,
    },
    {
      id: 'i4',
      productId: 'p4',
      productName: 'Leche entera',
      category: 'LACTEOS_Y_HUEVOS',
      quantity: 2,
      unit: 'L',
      servings: 8,
      estimatedCostEur: 1.2,
      catalogued: true,
      checked: false,
      productUrl: null,
    },
    {
      id: 'i5',
      productId: 'p5',
      productName: 'Leche entera',
      category: 'LACTEOS_Y_HUEVOS',
      quantity: 1,
      unit: 'BOLSA',
      servings: null,
      estimatedCostEur: 1.85,
      catalogued: true,
      checked: false,
      productUrl: null,
    },
  ],
  budget: { weeklyEur: 24.6, monthlyEur: 106.52 },
};

const avenaProduct: ShoppingProduct = {
  id: 'p1',
  name: 'Avena 1 kg',
  url: 'https://tienda.example/avena',
  estimatedPriceEur: 1.95,
};

const lecheP4: ShoppingProduct = {
  id: 'p4',
  name: 'Leche entera',
  estimatedPriceEur: 1.2,
};

const lecheP5: ShoppingProduct = {
  id: 'p5',
  name: 'Leche entera',
  estimatedPriceEur: 1.85,
};

describe('ShoppingPage', () => {
  beforeEach(() => {
    getListMock.mockReset();
    setCheckedMock.mockReset();
    listProductsMock.mockReset();
    updateProductMock.mockReset();
    regenerateListMock.mockReset();
    updateQuantityMock.mockReset();
    deleteItemMock.mockReset();
    addManualItemMock.mockReset();
    listPantryMock.mockReset();
    listPantryMock.mockResolvedValue([]);
    upsertPantryMock.mockReset();
    deletePantryMock.mockReset();
    listFoodsMock.mockReset();
    listFoodsMock.mockResolvedValue([]);
    listStoreProductsMock.mockReset();
    listStoreProductsMock.mockResolvedValue([]);
  });

  afterEach(() => {
    vi.unstubAllEnvs();
  });

  it('renders category tabs (Todas + distinct categories) with items grouped under "Todas" by default', async () => {
    getListMock.mockResolvedValue(list);

    renderPage();

    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeChecked();

    // "Todas" tab is selected by default and covers every item across categories (FOR-111/FOR-106).
    const todasTab = screen.getByRole('tab', { name: /Todas \(5\)/ });
    expect(todasTab).toHaveAttribute('aria-selected', 'true');

    // One tab per distinct category present in the list.
    expect(screen.getByRole('tab', { name: /Cereales y legumbres/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Proteínas/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Lácteos y huevos/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Otros/ })).toBeInTheDocument();

    // Per-item row (FOR-164): quantity number and unit now live in separate
    // CANTIDAD/UNIDAD columns; servings detail + price alongside, scoped to
    // the Avena row.
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;
    expect(within(avenaRow).getByText('2')).toBeInTheDocument();
    expect(within(avenaRow).getByText('kg')).toBeInTheDocument();
    expect(within(avenaRow).getByText('4 raciones')).toBeInTheDocument();
    expect(within(avenaRow).getByText(/3\.90/)).toBeInTheDocument();

    // Detergente (non-food, servings: null) shows quantity + unit only, no
    // servings detail (tests.md edge case). UD renders as "unidades" (FOR-164).
    const detergenteCheckbox = screen.getByRole('checkbox', { name: /Detergente/ });
    const detergenteRow = detergenteCheckbox.closest('li') as HTMLElement;
    expect(within(detergenteRow).getByText('1')).toBeInTheDocument();
    expect(within(detergenteRow).getByText('unidades')).toBeInTheDocument();
    expect(within(detergenteRow).queryByText(/raciones/)).not.toBeInTheDocument();

    // Unrecognized unit value ("BOLSA") renders as raw text instead of
    // crashing or being hidden (tests.md edge case). Two "Leche entera" rows
    // exist (FOR-111 regression fixture); find the one carrying it.
    const lecheRows = screen
      .getAllByRole('checkbox', { name: /Leche entera/ })
      .map((checkbox) => checkbox.closest('li') as HTMLElement);
    const lechePackRow = lecheRows.find((row) => within(row).queryByText(/BOLSA/));
    expect(lechePackRow).toBeDefined();
    expect(within(lechePackRow as HTMLElement).getByText(/BOLSA/)).toBeInTheDocument();

    // Resumen del panel lateral: total de la semana, cifras de la lista y fecha de generación.
    const summary = screen.getByRole('region', { name: 'Compra de esta semana' });
    expect(within(summary).getByText(/24\.60/)).toBeInTheDocument();
    expect(within(summary).getByText('Productos')).toBeInTheDocument();
    expect(within(summary).getByText('5')).toBeInTheDocument();
    expect(within(summary).getByText('1 de 5 comprados')).toBeInTheDocument();
    // El fixture siempre trae fecha; el nulo es el caso de «lista sin generar», que tiene su
    // propio test más abajo.
    expect(
      within(summary).getByText(`Generada ${formatGeneratedAt(list.generatedAt!)}`),
    ).toBeInTheDocument();

    // "Porciones" (FOR-164): sums per-item servings, skipping non-food items
    // (Detergente / second Leche row, servings: null) — 4 + 6 + 8 = 18 for this fixture.
    expect(within(summary).getByText('Porciones')).toBeInTheDocument();
    expect(within(summary).getByText('18')).toBeInTheDocument();
  });

  it('filters the rendered items when a category tab is selected; aria-selected updates accordingly', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('tab', { name: /Proteínas/ }));

    expect(screen.getByRole('tab', { name: /Proteínas/ })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: /^Todas/ })).toHaveAttribute('aria-selected', 'false');
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /Avena 1 kg/ })).not.toBeInTheDocument();
  });

  it('shows all items again when "Todas" is selected after filtering', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('tab', { name: /Proteínas/ }));
    expect(screen.queryByRole('checkbox', { name: /Avena 1 kg/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: /^Todas/ }));
    expect(screen.getByRole('checkbox', { name: /Avena 1 kg/ })).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeInTheDocument();
  });

  it('finds items by name ignoring accents and case, and says so when nothing matches', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.type(screen.getByRole('searchbox', { name: 'Buscar en la lista' }), 'POLLÓ');
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /Avena 1 kg/ })).not.toBeInTheDocument();

    await user.type(screen.getByRole('searchbox', { name: 'Buscar en la lista' }), 'xyz');
    expect(screen.getByText('Ningún artículo coincide con lo que buscas.')).toBeInTheDocument();
  });

  it('hides bought items while "Ocultar comprados" is pressed', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Pollo 1 kg/ });

    const toggle = screen.getByRole('button', { name: 'Ocultar comprados' });
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-pressed', 'true');
    expect(screen.queryByRole('checkbox', { name: /Pollo 1 kg/ })).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /Avena 1 kg/ })).toBeInTheDocument();

    await user.click(toggle);
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeInTheDocument();
  });

  it('folds a category group from its header, which shows its count, progress and subtotal', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Pollo 1 kg/ });

    const header = screen.getByRole('button', { name: /^Proteínas/ });
    expect(header).toHaveAttribute('aria-expanded', 'true');
    expect(header).toHaveTextContent('1 de 1 comprados');
    expect(header).toHaveTextContent('16.50 €');

    await user.click(header);
    expect(header).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByRole('checkbox', { name: /Pollo 1 kg/ })).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /Avena 1 kg/ })).toBeInTheDocument();
  });

  it('sums up the week in the mobile sheet, with the pantry count and a shortcut to add an item', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    // La hoja solo se ve por debajo de 1100px; jsdom no evalúa media queries y la deja oculta.
    const sheet = await screen.findByRole('region', { name: 'Resumen rápido', hidden: true });

    expect(within(sheet).getByText(/24\.60/)).toBeInTheDocument();
    expect(within(sheet).getByText(/5 productos · 1 comprados/)).toBeInTheDocument();
    expect(
      await within(sheet).findByRole('link', { name: 'Despensa · 0', hidden: true }),
    ).toHaveAttribute('href', '#shopping-pantry-heading');
    // Sin comidas sin cubrir no hay acceso al aviso.
    expect(
      within(sheet).queryByRole('link', { name: /sin cubrir/, hidden: true }),
    ).not.toBeInTheDocument();

    await user.click(within(sheet).getByRole('button', { name: 'Nuevo artículo', hidden: true }));
    expect(await screen.findByRole('dialog', { name: 'Añadir artículo' })).toBeInTheDocument();
  });

  it('groups items with category OTROS under a clearly-labelled "Otros" tab', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('tab', { name: /Otros/ }));

    expect(screen.getByRole('checkbox', { name: /Detergente/ })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /Avena 1 kg/ })).not.toBeInTheDocument();
  });

  it('checks an item and reflects the new state', async () => {
    getListMock.mockResolvedValue(list);
    setCheckedMock.mockResolvedValue({ id: 'i1', checked: true });
    const user = userEvent.setup();

    renderPage();
    const checkbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(checkbox);

    await waitFor(() => expect(setCheckedMock).toHaveBeenCalledWith('i1', true));
    expect(await screen.findByRole('checkbox', { name: /Avena 1 kg/ })).toBeChecked();
  });

  it('shows a success notification after toggling an item (FOR-63)', async () => {
    getListMock.mockResolvedValue(list);
    setCheckedMock.mockResolvedValue({ id: 'i1', checked: true });
    const user = userEvent.setup();

    renderPage();
    await user.click(await screen.findByRole('checkbox', { name: /Avena 1 kg/ }));

    const region = screen.getByRole('log');
    expect(await within(region).findByText(/actualizado/i)).toBeInTheDocument();
  });

  it('de-duplicates the toast on rapid repeated toggles of the same item (edge case)', async () => {
    getListMock.mockResolvedValue(list);
    setCheckedMock.mockResolvedValue({ id: 'i1', checked: true });
    const user = userEvent.setup();

    renderPage();
    const checkbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    await user.click(checkbox);
    await waitFor(() => expect(setCheckedMock).toHaveBeenCalledTimes(1));
    await user.click(checkbox);
    await waitFor(() => expect(setCheckedMock).toHaveBeenCalledTimes(2));

    const region = screen.getByRole('log');
    expect(within(region).getAllByText(/actualizado/i)).toHaveLength(1);
  });

  it('shows an error and preserves the list when a toggle fails', async () => {
    getListMock.mockResolvedValue(list);
    setCheckedMock.mockRejectedValue(new Error('network'));
    const user = userEvent.setup();

    renderPage();
    await user.click(await screen.findByRole('checkbox', { name: /Avena 1 kg/ }));

    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo actualizar');
    // List preserved.
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeInTheDocument();
  });

  it('opens a confirm dialog on "Generar nueva lista"; cancelling sends no request and leaves the list unchanged (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: 'Generar nueva lista' }));

    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Cancelar' }));

    expect(regenerateListMock).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /Avena 1 kg/ })).toBeInTheDocument();
  });

  it('confirming regenerate calls the command, shows a success toast and refreshes the list (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);
    const regenerated: ShoppingList = {
      ...list,
      generatedAt: '2026-07-13T09:00:00Z',
      items: list.items.map((item) => ({ ...item, checked: false })),
    };
    regenerateListMock.mockResolvedValue(regenerated);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: 'Generar nueva lista' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Generar nueva lista' }));

    await waitFor(() => expect(regenerateListMock).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    const region = screen.getByRole('log');
    expect(await within(region).findByText(/regenerad/i)).toBeInTheDocument();
    expect(
      screen.getByText(`Generada ${formatGeneratedAt('2026-07-13T09:00:00Z')}`),
    ).toBeInTheDocument();
  });

  it('shows a clear error and leaves the list unchanged when regenerate fails (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);
    regenerateListMock.mockRejectedValue(new Error('network'));
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: 'Generar nueva lista' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Generar nueva lista' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(/No se pudo regenerar/);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    // List state unchanged (FOR-63 edge case: failed action -> no side effect).
    expect(screen.getByRole('checkbox', { name: /Pollo 1 kg/ })).toBeChecked();
  });

  it('clicking "+" updates both quantity and estimated cost from the response (FOR-118)', async () => {
    const updatedList: ShoppingList = {
      ...list,
      items: list.items.map((it) =>
        it.id === 'i1' ? { ...it, quantity: 3, estimatedCostEur: 5.85 } : it,
      ),
      budget: { weeklyEur: 26.55, monthlyEur: 114.96 },
    };
    getListMock.mockResolvedValueOnce(list).mockResolvedValueOnce(updatedList);
    updateQuantityMock.mockResolvedValue({
      id: 'i1',
      quantity: 3,
      estimatedCostEur: 5.85,
      unit: 'KG',
    });
    const user = userEvent.setup();

    renderPage();
    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;

    await user.click(
      within(avenaRow).getByRole('button', { name: /Aumentar cantidad de Avena 1 kg/ }),
    );

    await waitFor(() => expect(updateQuantityMock).toHaveBeenCalledWith('i1', 3));
    expect(await within(avenaRow).findByText('3')).toBeInTheDocument();
    expect(within(avenaRow).getByText(/5\.85/)).toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Compra de esta semana' })).getByText(/26\.55/),
    ).toBeInTheDocument();
  });

  it('disables "-" at quantity 1, sending no request (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);
    const user = userEvent.setup();

    renderPage();
    const detergenteCheckbox = await screen.findByRole('checkbox', { name: /Detergente/ });
    const detergenteRow = detergenteCheckbox.closest('li') as HTMLElement;

    const decrement = within(detergenteRow).getByRole('button', {
      name: /Disminuir cantidad de Detergente/,
    });
    expect(decrement).toBeDisabled();

    await user.click(decrement);
    expect(updateQuantityMock).not.toHaveBeenCalled();
  });

  it('shows an uncatalogued item without inventing a price or unusable product actions', async () => {
    getListMock.mockResolvedValue({
      weekStartDate: '2026-08-03',
      status: 'ACTIVE',
      generatedAt: '2026-08-03T08:00:00Z',
      source: 'PLAN',
      sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
      sourcePlanName: 'Plan semanal',
      stale: false,
      items: [
        {
          id: 'unknown-item',
          productId: 'quinoa',
          productName: 'quinoa',
          category: 'OTROS',
          quantity: 1,
          unit: 'UD',
          servings: null,
          estimatedCostEur: null,
          catalogued: false,
          checked: false,
          productUrl: null,
        },
      ],
      budget: { weeklyEur: 0, monthlyEur: 0 },
    });

    renderPage();
    const checkbox = await screen.findByRole('checkbox', { name: 'quinoa' });
    const row = checkbox.closest('li') as HTMLElement;

    expect(within(row).getByText('Sin precio')).toBeInTheDocument();
    expect(within(row).queryByText(/0\.00/)).not.toBeInTheDocument();
    expect(
      within(row).queryByRole('button', { name: /cantidad de quinoa/i }),
    ).not.toBeInTheDocument();
    expect(
      within(row).queryByRole('button', { name: /Editar producto quinoa/ }),
    ).not.toBeInTheDocument();
  });

  it('keeps product actions for a catalogued item whose price is still unknown', async () => {
    getListMock.mockResolvedValue({
      weekStartDate: '2026-08-03',
      status: 'ACTIVE',
      generatedAt: '2026-08-03T08:00:00Z',
      source: 'PLAN',
      sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
      sourcePlanName: 'Plan semanal',
      stale: false,
      items: [
        {
          id: 'catalogued-item',
          productId: 'p1',
          productName: 'Avena',
          category: 'CEREALES_Y_LEGUMBRES',
          quantity: 1,
          unit: 'UD',
          servings: null,
          estimatedCostEur: null,
          catalogued: true,
          checked: false,
          productUrl: null,
        },
      ],
      budget: { weeklyEur: 0, monthlyEur: 0 },
    });

    renderPage();
    const checkbox = await screen.findByRole('checkbox', { name: 'Avena' });
    const row = checkbox.closest('li') as HTMLElement;

    expect(within(row).getByText('Sin precio')).toBeInTheDocument();
    expect(
      within(row).getByRole('button', { name: /Aumentar cantidad de Avena/ }),
    ).toBeInTheDocument();
    expect(within(row).getByRole('button', { name: /Editar producto Avena/ })).toBeInTheDocument();
  });

  it('reverts to the last known quantity and shows an error when a quantity edit fails, without a stuck pending state (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);
    updateQuantityMock.mockRejectedValue(new Error('network'));
    const user = userEvent.setup();

    renderPage();
    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;
    const increment = within(avenaRow).getByRole('button', {
      name: /Aumentar cantidad de Avena 1 kg/,
    });

    await user.click(increment);

    expect(await screen.findByRole('alert')).toHaveTextContent(/No se pudo actualizar/);
    // Reverted (never changed): still shows the original quantity.
    expect(within(avenaRow).getByText('2')).toBeInTheDocument();
    // Not stuck pending: the control is usable again.
    expect(increment).not.toBeDisabled();
  });

  it('serializes rapid repeated +/- clicks on the same item, disabling the row during flight (FOR-118 edge case)', async () => {
    getListMock.mockResolvedValue(list);
    let resolveUpdate: (value: {
      id: string;
      quantity: number;
      estimatedCostEur: number;
      unit: string;
    }) => void = () => {};
    updateQuantityMock.mockReturnValue(
      new Promise((resolve) => {
        resolveUpdate = resolve;
      }),
    );
    const user = userEvent.setup();

    renderPage();
    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;
    const increment = within(avenaRow).getByRole('button', {
      name: /Aumentar cantidad de Avena 1 kg/,
    });

    await user.click(increment);
    expect(increment).toBeDisabled();
    await user.click(increment);
    expect(updateQuantityMock).toHaveBeenCalledTimes(1);

    resolveUpdate({ id: 'i1', quantity: 3, estimatedCostEur: 5.85, unit: 'KG' });
    await waitFor(() => expect(increment).not.toBeDisabled());
  });

  it('disables the regenerate button while an item quantity edit is in flight (FOR-118 edge case)', async () => {
    getListMock.mockResolvedValue(list);
    updateQuantityMock.mockReturnValue(new Promise(() => {}));
    const user = userEvent.setup();

    renderPage();
    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;

    await user.click(
      within(avenaRow).getByRole('button', { name: /Aumentar cantidad de Avena 1 kg/ }),
    );

    expect(screen.getByRole('button', { name: 'Generar nueva lista' })).toBeDisabled();
  });

  it('renders a link-out control opening productUrl in a new tab; omits it when there is no productUrl (FOR-118)', async () => {
    getListMock.mockResolvedValue(list);

    renderPage();
    const avenaCheckbox = await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    const avenaRow = avenaCheckbox.closest('li') as HTMLElement;
    const polloRow = screen
      .getByRole('checkbox', { name: /Pollo 1 kg/ })
      .closest('li') as HTMLElement;

    const link = within(avenaRow).getByRole('link', { name: /Avena 1 kg/ });
    expect(link).toHaveAttribute('href', 'https://tienda.example/avena');
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', expect.stringContaining('noopener'));

    expect(within(polloRow).queryByRole('link')).not.toBeInTheDocument();
  });

  it('shows an error state with a retry action when the list fails to load', async () => {
    getListMock.mockRejectedValueOnce(new Error('network'));
    getListMock.mockResolvedValueOnce(list);
    const user = userEvent.setup();

    renderPage();

    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo cargar');

    await user.click(screen.getByRole('button', { name: /Reintentar/ }));

    expect(await screen.findByRole('checkbox', { name: /Avena 1 kg/ })).toBeInTheDocument();
    expect(getListMock).toHaveBeenCalledTimes(2);
  });

  it('shows a clear empty state with a 0.00 € total when there is no list this week', async () => {
    getListMock.mockResolvedValue({
      weekStartDate: '2026-07-06',
      status: 'ACTIVE',
      // Backfilled generatedAt (FOR-108 migration sentinel: weekStartDate at
      // midnight) — tests.md edge case: still renders a valid date on an
      // empty list, no crash from an empty servings aggregate.
      generatedAt: '2026-07-06T00:00:00Z',
      source: 'CATALOG',
      sourcePlanId: null,
      sourcePlanName: null,
      stale: false,
      items: [],
      budget: { weeklyEur: 0, monthlyEur: 0 },
    });

    renderPage();

    expect(
      await screen.findByText(/Todavía no has generado tu lista de la compra/),
    ).toBeInTheDocument();
    // Y la salida está a mano: el estado vacío ofrece generarla, no manda a otra pantalla.
    expect(screen.getAllByRole('button', { name: 'Generar nueva lista' }).length).toBeGreaterThan(
      0,
    );
    expect(screen.getAllByText(/0\.00/).length).toBeGreaterThan(0);
    expect(
      screen.getByText(`Generada ${formatGeneratedAt('2026-07-06T00:00:00Z')}`),
    ).toBeInTheDocument();
  });

  /**
   * Una cuenta que nunca generó su lista no tiene fecha que enseñar.
   *
   * <p>El servidor manda `generatedAt: null` ahí, y la tarjeta desaparece en vez de pintar una
   * fecha inventada junto al aviso de que la lista está sin generar.
   */
  it('hides the generated-on tile when the list was never generated', async () => {
    getListMock.mockResolvedValue({
      weekStartDate: '2026-08-03',
      status: 'ACTIVE',
      generatedAt: null,
      source: null,
      sourcePlanId: null,
      sourcePlanName: null,
      stale: false,
      items: [],
      budget: { weeklyEur: 0, monthlyEur: 0 },
    });

    renderPage();

    expect(
      await screen.findByText(/Todavía no has generado tu lista de la compra/),
    ).toBeInTheDocument();
    expect(screen.queryByText(/^Generada /)).not.toBeInTheDocument();
  });

  it('reaches the product price/URL edit entry point and saves changes', async () => {
    getListMock.mockResolvedValue(list);
    listProductsMock.mockResolvedValue([avenaProduct]);
    updateProductMock.mockResolvedValue({ ...avenaProduct, estimatedPriceEur: 2.1 });
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    // The item-list Card (titled after the selected category, "Todas" by
    // default) is also a direct sibling of the page <h1>, so it must render
    // as <h2> too (FOR-112). "Editar producto" is the unrelated Modal dialog
    // title, left untouched by this story.
    expect(screen.getByRole('heading', { name: 'Todas', level: 2 })).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Editar producto' })).toBeInTheDocument();
    const priceInput = await screen.findByLabelText('Precio estimado (€)');
    expect(priceInput).toHaveValue(1.95);

    await user.clear(priceInput);
    await user.type(priceInput, '2.10');
    await user.click(screen.getByRole('button', { name: 'Guardar' }));

    await waitFor(() =>
      expect(updateProductMock).toHaveBeenCalledWith(
        'p1',
        expect.objectContaining({
          name: 'Avena 1 kg',
          url: 'https://tienda.example/avena',
          estimatedPriceEur: 2.1,
        }),
      ),
    );
    expect(await screen.findByText('Producto actualizado.')).toBeInTheDocument();
  });

  it('shows the shared LoadingState while the product loads in the edit modal (FOR-113)', async () => {
    getListMock.mockResolvedValue(list);
    let resolveProducts: (products: ShoppingProduct[]) => void = () => {};
    listProductsMock.mockReturnValue(
      new Promise((resolve) => {
        resolveProducts = resolve;
      }),
    );
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    // The shared LoadingState wraps role="status" in a <div> (with a spinner
    // span alongside the message); the old inline markup put role="status"
    // directly on a bare <p>. Asserting the tag name proves the shared
    // component rendered, not just matching copy (FOR-113).
    const status = screen.getByRole('status');
    expect(status.tagName).toBe('DIV');
    expect(status).toHaveTextContent('Cargando producto…');

    resolveProducts([avenaProduct]);
    expect(await screen.findByLabelText('Precio estimado (€)')).toBeInTheDocument();
  });

  it('shows the shared ErrorState with the existing message when the product fails to load, without a retry action (FOR-113)', async () => {
    getListMock.mockResolvedValue(list);
    listProductsMock.mockRejectedValueOnce(new Error('network'));
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    const alert = await screen.findByRole('alert');
    // The shared ErrorState wraps role="alert" in a <div> with an icon; the
    // old inline markup put role="alert" directly on a bare <p>. Asserting
    // the tag name proves the shared component rendered (FOR-113).
    expect(alert.tagName).toBe('DIV');
    expect(alert).toHaveTextContent('No se pudo cargar el producto. Inténtalo de nuevo.');
    // No retry inside the modal — closing and reopening it is the retry path.
    expect(within(alert).queryByRole('button', { name: 'Reintentar' })).not.toBeInTheDocument();
  });

  it('shows the dev-only error detail in the edit modal when showDetail is on (FOR-113)', async () => {
    vi.stubEnv('DEV', true);
    getListMock.mockResolvedValue(list);
    listProductsMock.mockRejectedValueOnce(new ApiRequestError(500, 'Backend unavailable'));
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    await screen.findByRole('alert');
    expect(screen.getByText('Backend unavailable')).toBeInTheDocument();
  });

  it('never shows the error detail in the edit modal when showDetail is off — production guard (FOR-113)', async () => {
    vi.stubEnv('DEV', false);
    getListMock.mockResolvedValue(list);
    listProductsMock.mockRejectedValueOnce(new ApiRequestError(500, 'Backend unavailable'));
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    await screen.findByRole('alert');
    expect(screen.queryByText('Backend unavailable')).not.toBeInTheDocument();
  });

  it('shows a not-found message when no product matches the item id', async () => {
    getListMock.mockResolvedValue(list);
    listProductsMock.mockResolvedValue([]);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));

    // Not-found renders the shared EmptyState (role="status"), distinct from
    // the error state's role="alert" — "not found" isn't retry-recoverable
    // (FOR-113 spec Open Question).
    const notFound = await screen.findByText(/No se pudo encontrar el producto/);
    expect(notFound.closest('[role="status"]')).toBeInTheDocument();
  });

  it('resolves distinct products by id even when two items share the same product name (regression guard)', async () => {
    getListMock.mockResolvedValue(list);
    listProductsMock.mockResolvedValue([lecheP4, lecheP5]);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    const editButtons = screen.getAllByRole('button', { name: /Editar producto Leche entera/ });
    expect(editButtons).toHaveLength(2);

    await user.click(editButtons[0]);
    expect(await screen.findByLabelText('Precio estimado (€)')).toHaveValue(1.2);
    // Modal.tsx exposes two "Cerrar"-named controls (the icon close button and
    // the footer action) — either closes it; index 0 is enough here.
    await user.click(screen.getAllByRole('button', { name: 'Cerrar' })[0]);

    await user.click(editButtons[1]);
    expect(await screen.findByLabelText('Precio estimado (€)')).toHaveValue(1.85);
  });

  it('shows a not-found state when productId no longer resolves, even if another product shares the item name (regression guard)', async () => {
    getListMock.mockResolvedValue({
      weekStartDate: '2026-07-06',
      status: 'ACTIVE',
      generatedAt: '2026-07-06T08:00:00Z',
      source: 'CATALOG',
      sourcePlanId: null,
      sourcePlanName: null,
      stale: false,
      items: [
        {
          id: 'ig',
          productId: 'p999',
          productName: 'Producto fantasma',
          category: 'OTROS',
          quantity: 1,
          unit: 'UD',
          servings: null,
          estimatedCostEur: 2.5,
          catalogued: true,
          checked: false,
        },
      ],
      budget: { weeklyEur: 2.5, monthlyEur: 10 },
    });
    listProductsMock.mockResolvedValue([
      { id: 'p1', name: 'Producto fantasma', estimatedPriceEur: 5 },
    ]);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Producto fantasma/ });

    await user.click(screen.getByRole('button', { name: /Editar producto Producto fantasma/ }));

    const notFound = await screen.findByText(/No se pudo encontrar el producto/);
    expect(notFound.closest('[role="status"]')).toBeInTheDocument();
  });

  it('has no accessibility violations in the default tabs + list state (FOR-114)', async () => {
    getListMock.mockResolvedValue(list);

    const { container } = renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(await axe(container)).toHaveNoViolations();
  });

  it('has no accessibility violations with the product-edit modal open (FOR-114)', async () => {
    getListMock.mockResolvedValue(list);
    listProductsMock.mockResolvedValue([avenaProduct]);
    const user = userEvent.setup();

    const { container } = renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    await user.click(screen.getByRole('button', { name: /Editar producto Avena 1 kg/ }));
    await screen.findByLabelText('Precio estimado (€)');

    expect(await axe(container)).toHaveNoViolations();
  });

  it('has no accessibility violations once the toggle success toast has settled (FOR-63 aria-live, FOR-114)', async () => {
    getListMock.mockResolvedValue(list);
    setCheckedMock.mockResolvedValue({ id: 'i1', checked: true });
    const user = userEvent.setup();

    const { container } = renderPage();
    await user.click(await screen.findByRole('checkbox', { name: /Avena 1 kg/ }));
    // Scan only after the toast has actually rendered into the `aria-live`
    // region -- scanning immediately after the click would race the async
    // notification and scan a stale snapshot mid-update (FOR-114 edge case).
    const region = screen.getByRole('log');
    await within(region).findByText(/actualizado/i);

    expect(await axe(container)).toHaveNoViolations();
  });

  it('shows the source plan name in the subtitle when generated from a plan', async () => {
    getListMock.mockResolvedValue(list);

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(screen.getByText(/Generada a partir de/)).toHaveTextContent(
      'Generada a partir de Recomposición 12 semanas.',
    );
    expect(screen.queryByText(/ya no corresponde a tu plan/)).not.toBeInTheDocument();
  });

  it('states truthfully when the list was generated from the catalog instead of a plan', async () => {
    getListMock.mockResolvedValue({
      ...list,
      source: 'CATALOG',
      sourcePlanId: null,
      sourcePlanName: null,
      stale: false,
    });

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(screen.getByText('Sin plan para esta semana: catálogo completo.')).toBeInTheDocument();
    expect(screen.queryByText(/Generada a partir de/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Generada para tu plan/)).not.toBeInTheDocument();
  });

  it('shows a fallback subtitle when generated from a plan that was later deleted', async () => {
    getListMock.mockResolvedValue({
      ...list,
      source: 'PLAN',
      sourcePlanId: null,
      sourcePlanName: null,
      stale: true,
    });

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(screen.getByText('Generada a partir de un plan anterior.')).toBeInTheDocument();
  });

  it('shows the stale notice when the plan changed and clears it after regenerating', async () => {
    getListMock.mockResolvedValue({ ...list, stale: true });
    regenerateListMock.mockResolvedValue({
      ...list,
      sourcePlanName: 'Plan actualizado',
      stale: false,
      generatedAt: '2026-07-13T09:00:00Z',
    });
    const user = userEvent.setup();

    const { container } = renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(
      screen.getByText('Esta lista ya no corresponde a tu plan de esta semana.'),
    ).toBeInTheDocument();
    expect(await axe(container)).toHaveNoViolations();

    await user.click(screen.getByRole('button', { name: 'Regenerar lista' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Generar nueva lista' }));

    await waitFor(() => expect(regenerateListMock).toHaveBeenCalledTimes(1));
    expect(screen.queryByText(/ya no corresponde a tu plan/)).not.toBeInTheDocument();
    expect(screen.getByText(/Generada a partir de/)).toHaveTextContent(
      'Generada a partir de Plan actualizado.',
    );
  });
});

describe('category filtering helpers (FOR-111)', () => {
  const items: ShoppingItem[] = [
    {
      id: 'i1',
      productId: 'p1',
      productName: 'Avena',
      category: 'CEREALES_Y_LEGUMBRES',
      quantity: 1,
      unit: 'UD',
      servings: null,
      estimatedCostEur: 1,
      catalogued: true,
      checked: false,
    },
  ];

  it('summarizes each category present, in canonical order, adding up only the priced lines', () => {
    const summaries = summarizeCategories([
      ...items,
      { ...items[0], id: 'i2', productName: 'Pollo', category: 'PROTEINAS', checked: true },
      { ...items[0], id: 'i3', productName: 'Arroz', estimatedCostEur: 2.5, checked: true },
      { ...items[0], id: 'i4', productName: 'Pan', estimatedCostEur: null },
    ]);
    expect(summaries).toEqual([
      { key: 'PROTEINAS', label: 'Proteínas', count: 1, checkedCount: 1, costEur: 1 },
      {
        key: 'CEREALES_Y_LEGUMBRES',
        label: 'Cereales y legumbres',
        count: 3,
        checkedCount: 1,
        costEur: 3.5,
      },
    ]);
  });

  it('falls back an unrecognized/empty category into the "Otros" bucket instead of hiding the item', () => {
    const withUnknown: ShoppingItem[] = [
      ...items,
      {
        id: 'i2',
        productId: 'p2',
        productName: 'Producto sin categoría',
        category: '',
        quantity: 1,
        unit: 'UD',
        servings: null,
        estimatedCostEur: 1,
        catalogued: true,
        checked: false,
      },
    ];

    const summaries = summarizeCategories(withUnknown);
    expect(summaries.find((summary) => summary.key === 'OTROS')?.count).toBe(1);
    expect(filterItemsByCategory(withUnknown, 'OTROS')).toHaveLength(1);
  });

  it('returns an empty array — not a crash — for a category key with no matching items (e.g. a stale selection after a list refresh)', () => {
    expect(filterItemsByCategory(items, 'PROTEINAS')).toEqual([]);
  });

  it('"ALL" returns every item unfiltered', () => {
    expect(filterItemsByCategory(items, 'ALL')).toEqual(items);
  });
});

describe('item display helpers (FOR-117)', () => {
  it('maps known ShoppingUnit values to their display label (FOR-164: dedicated UNIDAD column)', () => {
    expect(unitLabel('UD')).toBe('unidades');
    expect(unitLabel('G')).toBe('g');
    expect(unitLabel('KG')).toBe('kg');
    expect(unitLabel('L')).toBe('L');
    expect(unitLabel('PAQUETE')).toBe('paquetes');
  });

  it('falls back to the raw value for an unrecognized unit instead of crashing or hiding it', () => {
    expect(unitLabel('BOLSA')).toBe('BOLSA');
  });

  it('formats generatedAt consistently with the app-wide day/month/hour/minute date pattern', () => {
    const formatted = formatGeneratedAt('2026-07-06T08:00:00Z');
    // Same shape as IntegrationsSection's lastSyncFormatter output: day,
    // short month, hour:minute — not asserting an exact string to stay
    // independent of the test runner's timezone.
    expect(formatted).toMatch(/\d{1,2}\s\D+\s\d{1,2}:\d{2}/);
  });

  it('formats a pre-migration/backfilled generatedAt as a valid date, not blank text', () => {
    expect(formatGeneratedAt('2026-07-06T00:00:00Z')).not.toBe('');
  });

  it('sums per-item servings for the Porciones tile, skipping non-food items (servings: null)', () => {
    expect(
      totalServings([{ servings: 4 }, { servings: 6 }, { servings: null }, { servings: 8 }]),
    ).toBe(18);
  });

  it('totals 0 for an empty list or a list of only non-food items, never a fabricated figure', () => {
    expect(totalServings([])).toBe(0);
    expect(totalServings([{ servings: null }, { servings: null }])).toBe(0);
  });

  it('displays the real week range from weekStartDate and removes an item on click', async () => {
    getListMock.mockResolvedValue(list);
    deleteItemMock.mockResolvedValue(undefined);
    const user = userEvent.setup();

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });
    expect(screen.getByText(/Semana del 6 - 12/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Quitar Avena 1 kg' }));
    await waitFor(() => expect(deleteItemMock).toHaveBeenCalledWith('i1'));
  });
});

describe('ShoppingPage plan uses (#304)', () => {
  const listWithUses: ShoppingList = {
    weekStartDate: '2026-07-06',
    status: 'ACTIVE',
    generatedAt: '2026-07-06T08:00:00Z',
    source: 'PLAN',
    sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
    sourcePlanName: 'Recomposición 12 semanas',
    stale: false,
    items: [
      {
        id: 'i-chicken',
        productId: 'p-chicken',
        productName: 'Pechuga de pollo',
        category: 'PROTEINAS',
        quantity: 3,
        unit: 'UD',
        servings: 3,
        packageSize: '1 kg',
        estimatedCostEur: 16.5,
        catalogued: true,
        checked: false,
        requiredGrams: 2100,
        uses: [
          {
            dayOfWeek: 'MONDAY',
            mealType: 'LUNCH',
            mealName: 'Comida',
            dishName: null,
            grams: 300,
          },
          {
            dayOfWeek: 'WEDNESDAY',
            mealType: 'LUNCH',
            mealName: 'Comida',
            dishName: 'Pollo con arroz y verduras',
            grams: 900,
          },
          {
            dayOfWeek: 'FRIDAY',
            mealType: 'DINNER',
            mealName: 'Cena',
            dishName: null,
            grams: 900,
          },
        ],
      },
      {
        id: 'i-manual',
        productId: 'p-soap',
        productName: 'Detergente',
        category: 'OTROS',
        quantity: 1,
        unit: 'UD',
        servings: null,
        packageSize: '1 L',
        estimatedCostEur: 4.2,
        catalogued: true,
        checked: false,
        requiredGrams: null,
        uses: [],
      },
    ],
    budget: { weeklyEur: 20.7, monthlyEur: 89.63 },
  };

  it('shows weekly coverage collapsed by default and expands per-day uses with recipe dish names on click', async () => {
    getListMock.mockResolvedValue(listWithUses);
    const user = userEvent.setup();

    const { container } = renderPage();

    const chickenCheckbox = await screen.findByRole('checkbox', { name: /Pechuga de pollo/ });
    const chickenRow = chickenCheckbox.closest('li') as HTMLElement;

    const toggle = within(chickenRow).getByRole('button', {
      name: /2100 g pedidos · 3 × 1 kg/,
    });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(within(chickenRow).queryByText('Lun · Comida · 300 g')).not.toBeInTheDocument();

    // Un artículo sin usos (catálogo o manual) nunca inventa usos ni muestra desplegable.
    const manualRow = screen
      .getByRole('checkbox', { name: /Detergente/ })
      .closest('li') as HTMLElement;
    expect(within(manualRow).queryByText(/pedidos/)).not.toBeInTheDocument();
    expect(within(manualRow).queryByRole('button', { name: /usos/i })).not.toBeInTheDocument();

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(within(chickenRow).getByText('Lun · Comida · 300 g')).toBeInTheDocument();
    expect(within(chickenRow).getByText('Mié · Comida · 900 g')).toBeInTheDocument();
    expect(within(chickenRow).getByText('Pollo con arroz y verduras')).toBeInTheDocument();
    expect(within(chickenRow).getByText('Vie · Cena · 900 g')).toBeInTheDocument();

    expect(await axe(container)).toHaveNoViolations();

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(within(chickenRow).queryByText('Lun · Comida · 300 g')).not.toBeInTheDocument();
  });
});

describe('ShoppingPage uncovered plan meals (#305)', () => {
  function uncoveredEntry(
    dayOfWeek: string,
    reason: ShoppingUncoveredReason,
    text: string,
    mealType = 'LUNCH',
    mealName = 'Comida',
  ): ShoppingUncoveredItem {
    return { dayOfWeek, mealType, mealName, reason, text };
  }

  const listWithUncovered: ShoppingList = {
    ...list,
    uncovered: [
      ...(
        [
          ['MONDAY', 'SNACK', 'Merienda'],
          ['TUESDAY', 'MID_MORNING', 'Media mañana'],
          ['WEDNESDAY', 'SNACK', 'Merienda'],
          ['THURSDAY', 'SNACK', 'Merienda'],
          ['FRIDAY', 'BREAKFAST', 'Desayuno'],
          ['SATURDAY', 'SNACK', 'Merienda'],
          ['SUNDAY', 'MID_MORNING', 'Media mañana'],
        ] as const
      ).map(([dayOfWeek, mealType, mealName]) =>
        uncoveredEntry(
          dayOfWeek,
          'INSTRUCTIONS_WITH_ITEMS',
          'Con una pieza de fruta. El Excel no dice cuál.',
          mealType,
          mealName,
        ),
      ),
      uncoveredEntry(
        'SUNDAY',
        'INSTRUCTIONS_ONLY',
        'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
      ),
      uncoveredEntry(
        'SUNDAY',
        'UNRESOLVED',
        'Receta no encontrada: guiso-borrado',
        'DINNER',
        'Cena',
      ),
    ],
  };

  it('renders the uncovered meals notice grouped cleanly, separate from items, and collapsible', async () => {
    getListMock.mockResolvedValue(listWithUncovered);
    const user = userEvent.setup();

    const { container } = renderPage();

    const heading = await screen.findByRole('heading', {
      name: 'Lo que esta lista no cubre',
      level: 2,
    });
    const notice = heading.closest('section') as HTMLElement;

    expect(within(notice).getByText('9 comidas')).toBeInTheDocument();
    expect(within(notice).getByText('7 veces')).toBeInTheDocument();
    expect(
      within(notice).getByText('Con una pieza de fruta. El Excel no dice cuál.'),
    ).toBeInTheDocument();
    expect(
      within(notice).getByText(
        'Lun · Merienda, Mar · Media mañana, Mié · Merienda, Jue · Merienda, Vie · Desayuno, Sáb · Merienda, Dom · Media mañana',
      ),
    ).toBeInTheDocument();
    expect(within(notice).getByText('Dom · Comida')).toBeInTheDocument();
    expect(
      within(notice).getByText(
        'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
      ),
    ).toBeInTheDocument();
    expect(within(notice).getByText('Dom · Cena')).toBeInTheDocument();
    expect(within(notice).getByText('Receta no encontrada: guiso-borrado')).toBeInTheDocument();
    expect(within(notice).getByText('Sin resolver')).toBeInTheDocument();

    // Ningún aviso aparece como artículo comprable ni altera el contador de productos ni el presupuesto.
    expect(screen.getByRole('tab', { name: /Todas \(5\)/ })).toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Compra de esta semana' })).getByText(/24\.60/),
    ).toBeInTheDocument();

    expect(await axe(container)).toHaveNoViolations();

    // Plegar y desplegar el aviso.
    const toggle = within(notice).getByRole('button', { name: /Ocultar/ });
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(
      within(notice).queryByText(
        'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
      ),
    ).not.toBeInTheDocument();

    await user.click(within(notice).getByRole('button', { name: /Ver detalle/ }));
    expect(
      within(notice).getByText(
        'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
      ),
    ).toBeInTheDocument();
  });

  it('starts collapsed when there are more than four distinct uncovered notices', async () => {
    getListMock.mockResolvedValue({
      ...list,
      uncovered: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'].map((day, index) =>
        uncoveredEntry(day, 'INSTRUCTIONS_ONLY', `Regla ${index + 1}`),
      ),
    });
    const user = userEvent.setup();

    renderPage();

    const heading = await screen.findByRole('heading', {
      name: 'Lo que esta lista no cubre',
      level: 2,
    });
    const notice = heading.closest('section') as HTMLElement;
    const toggle = within(notice).getByRole('button', { name: /Ver detalle/ });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(within(notice).queryByText('Regla 1')).not.toBeInTheDocument();

    await user.click(toggle);
    expect(within(notice).getByText('Regla 1')).toBeInTheDocument();
  });

  it('hides the uncovered notice for catalog lists and when uncovered is empty', async () => {
    getListMock.mockResolvedValue({
      ...list,
      source: 'CATALOG',
      sourcePlanId: null,
      sourcePlanName: null,
      uncovered: [],
    });

    renderPage();
    await screen.findByRole('checkbox', { name: /Avena 1 kg/ });

    expect(
      screen.queryByRole('heading', { name: 'Lo que esta lista no cubre' }),
    ).not.toBeInTheDocument();
  });
});

describe('ShoppingPage uncalculated quantity (#306)', () => {
  it('flags items with quantityCalculated=false and avoids presenting 1 as a calculated coverage', async () => {
    getListMock.mockResolvedValue({
      ...list,
      items: [
        {
          id: 'i-eggs',
          productId: 'p-eggs',
          productName: 'Huevos grandes L',
          category: 'LACTEOS_Y_HUEVOS',
          quantity: 3,
          unit: 'UD',
          servings: 14,
          packageSize: 'Paquete 12 ud',
          estimatedCostEur: 9.15,
          catalogued: true,
          checked: false,
          requiredGrams: 1680,
          quantityCalculated: true,
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: null,
              grams: 1680,
            },
          ],
        },
        {
          id: 'i-batata',
          productId: 'p-batata',
          productName: 'Boniato',
          category: 'CEREALES_Y_LEGUMBRES',
          quantity: 1,
          unit: 'UD',
          servings: 2,
          packageSize: 'kg',
          estimatedCostEur: 2.35,
          catalogued: true,
          checked: false,
          requiredGrams: 500,
          quantityCalculated: false,
          uses: [
            {
              dayOfWeek: 'TUESDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: null,
              grams: 500,
            },
          ],
        },
      ],
      budget: { weeklyEur: 11.5, monthlyEur: 49.8 },
    });

    const { container } = renderPage();

    const eggsRow = (await screen.findByRole('checkbox', { name: /Huevos grandes L/ })).closest(
      'li',
    ) as HTMLElement;
    expect(within(eggsRow).queryByText('Cantidad sin calcular')).not.toBeInTheDocument();
    expect(
      within(eggsRow).getByRole('button', { name: /1680 g pedidos · 3 × Paquete 12 ud/ }),
    ).toBeInTheDocument();

    const batataRow = screen
      .getByRole('checkbox', { name: /Boniato/ })
      .closest('li') as HTMLElement;
    expect(within(batataRow).getByText('Cantidad sin calcular')).toBeInTheDocument();
    const batataCoverage = within(batataRow).getByRole('button', { name: /500 g pedidos/ });
    expect(batataCoverage).not.toHaveTextContent(/1 ×/);
    expect(
      within(batataRow).getByRole('button', { name: 'Aumentar cantidad de Boniato' }),
    ).toBeEnabled();

    expect(await axe(container)).toHaveNoViolations();
  });
});

describe('ShoppingPage pantry, covered items and dual budget (#307)', () => {
  it('renders dual budget, pantry discount badge, covered-by-pantry uses, and pantry CRUD', async () => {
    const pantryEntry: PantryItem = {
      id: 'pan-1',
      foodId: 'whey-protein',
      foodName: 'Whey proteína',
      grams: 810,
      addedOn: '2026-07-13',
      expiresOn: null,
      expired: false,
      expiringSoon: false,
      daysUntilExpiry: null,
      source: 'AUTO',
      consumptionSource: 'DIARY',
      shelfLifeDays: null,
      nonPerishable: true,
    };
    listPantryMock.mockResolvedValue([pantryEntry]);
    listFoodsMock.mockResolvedValue([
      {
        id: 'oats',
        name: 'Copos de avena',
        kcal: 370,
        proteinG: 13,
        carbsG: 60,
        fatG: 7,
        nonPerishable: true,
        shelfLifeDays: null,
      },
    ]);
    upsertPantryMock.mockResolvedValue({
      ...pantryEntry,
      grams: 500,
      source: 'MANUAL',
      consumptionSource: null,
    });
    deletePantryMock.mockResolvedValue(undefined);

    getListMock.mockResolvedValue({
      ...list,
      items: [
        {
          id: 'i-oats',
          productId: 'p-oats',
          productName: 'Copos de avena',
          category: 'CEREALES_Y_LEGUMBRES',
          quantity: 1,
          unit: 'UD',
          servings: 3,
          packageSize: '800 g',
          estimatedCostEur: 1.45,
          catalogued: true,
          checked: false,
          requiredGrams: 900,
          quantityCalculated: true,
          foodId: 'oats',
          pantryDeductedGrams: 600,
          coveredByPantry: false,
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: null,
              grams: 900,
            },
          ],
        },
        {
          id: 'i-whey',
          productId: 'p-whey',
          productName: 'Whey proteína 1 kg',
          category: 'PROTEINAS',
          quantity: 0,
          unit: 'UD',
          servings: 2,
          packageSize: '1 kg',
          estimatedCostEur: 0,
          catalogued: true,
          checked: false,
          requiredGrams: 190,
          quantityCalculated: true,
          foodId: 'whey-protein',
          pantryDeductedGrams: 190,
          coveredByPantry: true,
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Bol de avena y proteína',
              grams: 190,
            },
          ],
        },
      ],
      budget: {
        weeklyEur: 1.45,
        monthlyEur: 6.28,
        weeklyThresholdEur: 120,
        overThreshold: false,
        weeklyConsumptionEur: 5.81,
        consumptionOmittedItems: 1,
      },
    });

    const user = userEvent.setup();
    const { container } = renderPage();

    // Presupuesto dual visible
    expect(
      await screen.findByRole('heading', { name: 'Compra de esta semana', level: 2 }),
    ).toBeInTheDocument();
    const summary = screen.getByRole('region', { name: 'Compra de esta semana' });
    expect(within(summary).getByText('Lo que comes')).toBeInTheDocument();
    expect(within(summary).getByText(/5\.81/)).toBeInTheDocument();
    expect(within(summary).getByText('1 sin dato')).toBeInTheDocument();

    // Artículo parcialmente descontado muestra "600 g en despensa"
    const oatsRow = screen
      .getByRole('checkbox', { name: /Copos de avena/ })
      .closest('li') as HTMLElement;
    expect(within(oatsRow).getByText('600 g en despensa')).toBeInTheDocument();

    // Artículo cubierto por la despensa no lleva checkbox pero conserva sus usos desplegables
    const coveredHeading = screen.getByRole('heading', {
      name: 'Cubierto por la despensa',
      level: 2,
    });
    const coveredSection = coveredHeading.closest('section') as HTMLElement;
    expect(within(coveredSection).queryByRole('checkbox')).not.toBeInTheDocument();
    await user.click(
      within(coveredSection).getByRole('button', {
        name: /190 g pedidos · cubierto por la despensa/,
      }),
    );
    expect(within(coveredSection).getByText('Bol de avena y proteína')).toBeInTheDocument();

    // Panel de despensa: editar y borrar existencia
    const pantryHeading = screen.getByRole('heading', { name: 'Despensa', level: 2 });
    const pantrySection = pantryHeading.closest('section') as HTMLElement;
    expect(within(pantrySection).getByText('810 g')).toBeInTheDocument();
    expect(within(pantrySection).getByText(/Descontado según tu diario/)).toBeInTheDocument();
    expect(
      within(pantrySection).getByText(/existencias automáticas sale según tu diario/),
    ).toBeInTheDocument();

    await user.click(
      within(pantrySection).getByRole('button', { name: 'Editar existencias de Whey proteína' }),
    );
    const dialog = await screen.findByRole('dialog', { name: 'Ajustar Whey proteína' });
    const gramsInput = within(dialog).getByLabelText('Gramos disponibles');
    await user.clear(gramsInput);
    await user.type(gramsInput, '500');
    await user.click(within(dialog).getByRole('button', { name: 'Guardar' }));
    await waitFor(() => expect(upsertPantryMock).toHaveBeenCalledWith('whey-protein', 500));

    await user.click(
      within(pantrySection).getByRole('button', { name: 'Quitar Whey proteína de la despensa' }),
    );
    await waitFor(() => expect(deletePantryMock).toHaveBeenCalledWith('whey-protein'));

    expect(await axe(container)).toHaveNoViolations();
  });

  it('highlights expiring-soon pantry items, shows expired items as not deducted with Quitar button, and keeps non-perishable calm (#326)', async () => {
    const pantry: PantryItem[] = [
      {
        id: 'pan-yogurt',
        foodId: 'yogurt',
        foodName: 'Yogur natural',
        grams: 300,
        addedOn: '2026-07-09',
        expiresOn: '2026-07-16',
        expired: false,
        expiringSoon: true,
        daysUntilExpiry: 2,
        source: 'AUTO',
        consumptionSource: 'PLAN',
        shelfLifeDays: 7,
        nonPerishable: false,
      },
      {
        id: 'pan-salad',
        foodId: 'salad',
        foodName: 'Ensalada preparada',
        grams: 100,
        addedOn: '2026-07-08',
        expiresOn: '2026-07-13',
        expired: true,
        expiringSoon: false,
        daysUntilExpiry: -1,
        source: 'MANUAL',
        consumptionSource: null,
        shelfLifeDays: 5,
        nonPerishable: false,
      },
      {
        id: 'pan-oats',
        foodId: 'oats',
        foodName: 'Copos de avena',
        grams: 600,
        addedOn: '2026-07-10',
        expiresOn: null,
        expired: false,
        expiringSoon: false,
        daysUntilExpiry: null,
        source: 'MANUAL',
        consumptionSource: null,
        shelfLifeDays: null,
        nonPerishable: true,
      },
    ];
    listPantryMock.mockResolvedValue(pantry);
    deletePantryMock.mockResolvedValue(undefined);
    getListMock.mockResolvedValue(list);

    const user = userEvent.setup();
    const { container } = renderPage();

    const pantrySection = (
      await screen.findByRole('heading', { name: 'Despensa', level: 2 })
    ).closest('section') as HTMLElement;

    const yogurtRow = (await within(pantrySection).findByText('Yogur natural')).closest(
      'li',
    ) as HTMLElement;
    expect(yogurtRow).toHaveAttribute('data-expiry-status', 'expiring-soon');
    expect(within(yogurtRow).getByText('Caduca pronto')).toBeInTheDocument();
    expect(within(yogurtRow).getByText(/Caduca el jueves/)).toBeInTheDocument();
    expect(within(yogurtRow).getByText(/Descontado según el plan/)).toBeInTheDocument();

    const saladRow = within(pantrySection)
      .getByText('Ensalada preparada')
      .closest('li') as HTMLElement;
    expect(saladRow).toHaveAttribute('data-expiry-status', 'expired');
    expect(within(saladRow).getByText('Caducado')).toBeInTheDocument();
    expect(within(saladRow).getByText(/Caducado, ya no se descuenta/)).toBeInTheDocument();
    const removeExpiredBtn = within(saladRow).getByRole('button', {
      name: 'Quitar Ensalada preparada de la despensa',
    });
    expect(removeExpiredBtn).toHaveTextContent('Quitar');
    await user.click(removeExpiredBtn);
    await waitFor(() => expect(deletePantryMock).toHaveBeenCalledWith('salad'));

    const oatsRow = within(pantrySection).getByText('Copos de avena').closest('li') as HTMLElement;
    expect(oatsRow).not.toHaveAttribute('data-expiry-status');
    expect(within(oatsRow).queryByText('Caduca pronto')).not.toBeInTheDocument();
    expect(within(oatsRow).getByText('Sin caducidad')).toBeInTheDocument();

    expect(await axe(container)).toHaveNoViolations();
  });
});

describe('ShoppingPage price staleness and unavailable products (#318)', () => {
  it('shows price age when stale, hides it when fresh, and flags unavailable products', async () => {
    getListMock.mockResolvedValue({
      ...list,
      items: [
        {
          ...list.items[0],
          id: 'i-fresh',
          productName: 'Atún claro al natural',
          estimatedCostEur: 1.35,
          priceSyncedAt: '2026-12-08T04:15:00Z',
          priceAgeDays: 2,
          priceStale: false,
          productAvailable: true,
        },
        {
          ...list.items[1],
          id: 'i-stale',
          productName: 'Almendra natural Hacendado',
          estimatedCostEur: 2.65,
          priceSyncedAt: '2026-11-28T04:15:00Z',
          priceAgeDays: 12,
          priceStale: true,
          productAvailable: true,
        },
        {
          ...list.items[2],
          id: 'i-unavailable',
          productName: 'Salmón fresco',
          estimatedCostEur: 9.98,
          priceSyncedAt: null,
          priceAgeDays: null,
          priceStale: true,
          productAvailable: false,
        },
      ],
    });

    const { container } = renderPage();

    const freshRow = (
      await screen.findByRole('checkbox', { name: /Atún claro al natural/ })
    ).closest('li') as HTMLElement;
    expect(
      within(freshRow).queryByText(/Precio de hace|Precio sin sincronizar/),
    ).not.toBeInTheDocument();
    expect(within(freshRow).queryByText('No disponible')).not.toBeInTheDocument();

    const staleRow = screen
      .getByRole('checkbox', { name: /Almendra natural Hacendado/ })
      .closest('li') as HTMLElement;
    expect(within(staleRow).getByText('Precio de hace 12 días')).toBeInTheDocument();
    expect(within(staleRow).queryByText('No disponible')).not.toBeInTheDocument();

    const unavailableRow = screen
      .getByRole('checkbox', { name: /Salmón fresco/ })
      .closest('li') as HTMLElement;
    expect(within(unavailableRow).getByText('No disponible')).toBeInTheDocument();
    expect(within(unavailableRow).getByText('Precio sin sincronizar')).toBeInTheDocument();

    expect(await axe(container)).toHaveNoViolations();
  });
});

describe('ShoppingPage manual items and uncovered shortcut (#324)', () => {
  const fruitDays = [
    ['MONDAY', 'SNACK', 'Merienda'],
    ['TUESDAY', 'MID_MORNING', 'Media mañana'],
    ['WEDNESDAY', 'SNACK', 'Merienda'],
    ['THURSDAY', 'SNACK', 'Merienda'],
    ['FRIDAY', 'BREAKFAST', 'Desayuno'],
    ['SATURDAY', 'SNACK', 'Merienda'],
    ['SUNDAY', 'MID_MORNING', 'Media mañana'],
  ] as const;

  const fruitUncovered = (coveredManually: boolean): ShoppingUncoveredItem[] =>
    fruitDays.map(([dayOfWeek, mealType, mealName]) => ({
      dayOfWeek,
      mealType,
      mealName,
      reason: 'INSTRUCTIONS_WITH_ITEMS',
      text: 'Con una pieza de fruta. El Excel no dice cuál.',
      coveredManually,
    }));

  it('adds Fruta ×7 from the uncovered notice and marks those meals as añadido a mano', async () => {
    const user = userEvent.setup();
    const initialList: ShoppingList = {
      ...list,
      uncovered: fruitUncovered(false),
    };
    const afterAdd: ShoppingList = {
      ...list,
      items: [
        ...list.items,
        {
          id: 'm-fruit',
          productId: null,
          productName: 'Fruta',
          category: 'OTROS',
          quantity: 7,
          unit: 'UD',
          servings: null,
          estimatedCostEur: null,
          catalogued: false,
          checked: false,
          origin: 'MANUAL',
        },
      ],
      uncovered: fruitUncovered(true),
    };
    getListMock.mockResolvedValue(initialList);
    addManualItemMock.mockResolvedValue(afterAdd);

    const { container } = renderPage();

    const addShortcut = await screen.findByRole('button', { name: 'Añadir a la lista' });
    await user.click(addShortcut);

    const dialog = screen.getByRole('dialog', { name: 'Añadir artículo' });
    const nameInput = within(dialog).getByLabelText('Artículo');
    const qtyInput = within(dialog).getByLabelText('Cantidad');
    expect(nameInput).toHaveValue('Con una pieza de fruta');
    expect(qtyInput).toHaveValue(7);

    await user.clear(nameInput);
    await user.type(nameInput, 'Fruta');
    await user.click(within(dialog).getByRole('button', { name: 'Añadir a la lista' }));

    await waitFor(() =>
      expect(addManualItemMock).toHaveBeenCalledWith({
        name: 'Fruta',
        quantity: 7,
        unit: 'UD',
        uncoveredText: 'Con una pieza de fruta. El Excel no dice cuál.',
      }),
    );

    const fruitRow = (await screen.findByRole('checkbox', { name: 'Fruta' })).closest(
      'li',
    ) as HTMLElement;
    expect(within(fruitRow).getByText('Manual')).toBeInTheDocument();
    expect(within(fruitRow).getByText('Sin precio')).toBeInTheDocument();
    expect(
      within(fruitRow).getByRole('button', { name: 'Aumentar cantidad de Fruta' }),
    ).toBeInTheDocument();
    expect(
      within(fruitRow).queryByRole('button', { name: 'Editar producto Fruta' }),
    ).not.toBeInTheDocument();
    expect(screen.getByText('Añadido a mano')).toBeInTheDocument();

    expect(await axe(container)).toHaveNoViolations();
  });

  it('searches catalog store products and submits storeProductId with quantity', async () => {
    const user = userEvent.setup();
    listStoreProductsMock.mockResolvedValue([
      {
        id: 'mercadona-4740',
        store: 'MERCADONA',
        name: 'Aceite de oliva virgen extra Hacendado',
        packageSize: 'Botella 1 L',
        priceEur: 4.8,
        category: 'GRASAS_Y_ACEITES',
        available: true,
      },
    ]);
    getListMock.mockResolvedValue(list);
    addManualItemMock.mockResolvedValue({
      ...list,
      items: [
        ...list.items,
        {
          id: 'm-oil',
          productId: 'p-oil',
          productName: 'Aceite de oliva virgen extra Hacendado',
          category: 'GRASAS_Y_ACEITES',
          quantity: 2,
          unit: 'UD',
          servings: null,
          estimatedCostEur: 9.6,
          catalogued: true,
          checked: false,
          origin: 'MANUAL',
        },
      ],
      budget: { weeklyEur: 34.2, monthlyEur: 148.09 },
    });

    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Añadir artículo' }));
    const dialog = screen.getByRole('dialog', { name: 'Añadir artículo' });

    const option = await within(dialog).findByRole('option', {
      name: /Aceite de oliva virgen extra Hacendado/,
    });
    await user.click(option);
    const qtyInput = within(dialog).getByLabelText('Cantidad (envases)');
    await user.clear(qtyInput);
    await user.type(qtyInput, '2');
    await user.click(within(dialog).getByRole('button', { name: 'Añadir a la lista' }));

    await waitFor(() =>
      expect(addManualItemMock).toHaveBeenCalledWith({
        storeProductId: 'mercadona-4740',
        quantity: 2,
        unit: 'UD',
      }),
    );
    expect(
      await screen.findByRole('checkbox', { name: 'Aceite de oliva virgen extra Hacendado' }),
    ).toBeInTheDocument();
  });
});
