import { describe, expect, it, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { ShoppingWidget } from './ShoppingWidget';
import {
  getShoppingList,
  listExpiringSoonPantryItems,
  type PantryItem,
  type ShoppingList,
} from '../../api/shopping';

vi.mock('../../api/shopping', () => ({
  getShoppingList: vi.fn(),
  listExpiringSoonPantryItems: vi.fn(),
}));

const shoppingMock = vi.mocked(getShoppingList);
const expiringMock = vi.mocked(listExpiringSoonPantryItems);

function renderWidget() {
  return render(
    <MemoryRouter>
      <ShoppingWidget />
    </MemoryRouter>,
  );
}

const list: ShoppingList = {
  weekStartDate: '2026-07-06',
  status: 'ACTIVE',
  generatedAt: '2026-07-06T08:00:00Z',
  source: 'PLAN',
  sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
  sourcePlanName: 'Plan semanal',
  stale: false,
  items: [
    {
      id: 'i1',
      productId: 'p1',
      productName: 'Avena',
      category: 'CEREALES_Y_LEGUMBRES',
      quantity: 1,
      unit: 'UD',
      servings: null,
      estimatedCostEur: 3.5,
      catalogued: true,
      checked: false,
    },
  ],
  budget: { weeklyEur: 103.8, monthlyEur: 451.2 },
};

describe('ShoppingWidget (Lista de compra)', () => {
  beforeEach(() => {
    shoppingMock.mockReset();
    expiringMock.mockReset();
    expiringMock.mockResolvedValue([]);
  });

  it('shows a loading state while the request resolves', () => {
    shoppingMock.mockReturnValue(new Promise(() => {}));

    renderWidget();

    expect(screen.getByRole('status')).toHaveTextContent('Cargando tu lista de compra');
  });

  it('renders a preview of the list items with product name and quantity + unit', async () => {
    shoppingMock.mockResolvedValue(list);

    renderWidget();

    expect(await screen.findByText('Avena')).toBeInTheDocument();
    // Abreviado solo en esta tarjeta: "unidades" se comía el nombre del producto.
    expect(screen.getByText('1 u')).toBeInTheDocument();
  });

  /*
   * Como en la tarjeta de menú de al lado: arriba lo que el producto ES, debajo
   * cuál de ellos. El catálogo no separa marca ni variedad — el nombre es un
   * solo texto libre —, así que la partición es por la primera palabra.
   */
  it('splits a product name into its head word and the rest', async () => {
    shoppingMock.mockResolvedValue({
      ...list,
      items: [{ ...list.items[0], productName: 'Atún claro al natural Hacendado' }],
    });

    renderWidget();

    expect(await screen.findByText('Atún')).toBeInTheDocument();
    expect(screen.getByText('claro al natural Hacendado')).toBeInTheDocument();
  });

  it('shows an empty state when the list has no items', async () => {
    shoppingMock.mockResolvedValue({ ...list, items: [] });

    renderWidget();

    // Loading and empty are both announced via role="status" (FOR-60 shared
    // states), so wait for the terminal content instead of the first match.
    await waitFor(() => {
      expect(screen.getByRole('status')).toHaveTextContent(
        'Aún no hay una lista de compra generada',
      );
    });
  });

  it('shows an error state when the request fails', async () => {
    shoppingMock.mockRejectedValue(new Error('network'));

    renderWidget();

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'No se pudo cargar tu lista de compra',
    );
  });

  it('links to the shopping feature page via "Ver lista completa"', async () => {
    shoppingMock.mockResolvedValue(list);

    renderWidget();

    expect(await screen.findByRole('link', { name: 'Ver lista completa' })).toHaveAttribute(
      'href',
      '/app/shopping-list',
    );
  });

  it('shows expiring-soon pantry stock and hides the banner when there is none (#326)', async () => {
    const expiring: PantryItem[] = [
      {
        id: 'pan-chicken',
        foodId: 'chicken',
        foodName: 'Pollo',
        grams: 400,
        addedOn: '2026-07-12',
        expiresOn: '2026-07-15',
        expired: false,
        expiringSoon: true,
        daysUntilExpiry: 1,
        source: 'AUTO',
        consumptionSource: 'DIARY',
        shelfLifeDays: 3,
        nonPerishable: false,
      },
      {
        id: 'pan-yogurt',
        foodId: 'yogurt',
        foodName: 'Yogur',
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
    ];
    shoppingMock.mockResolvedValue(list);
    expiringMock.mockResolvedValue(expiring);

    const { unmount } = renderWidget();

    expect(await screen.findByText(/Caduca pronto:/)).toBeInTheDocument();
    expect(screen.getByText(/Pollo \(mañana\), Yogur \(jueves\)/)).toBeInTheDocument();

    unmount();
    expiringMock.mockResolvedValue([]);
    renderWidget();

    expect(await screen.findByText('Avena')).toBeInTheDocument();
    expect(screen.queryByText(/Caduca pronto:/)).not.toBeInTheDocument();
  });

  it('still renders the shopping list preview if the expiring-soon lookup fails (#326)', async () => {
    shoppingMock.mockResolvedValue(list);
    expiringMock.mockRejectedValue(new Error('pantry unavailable'));

    renderWidget();

    expect(await screen.findByText('Avena')).toBeInTheDocument();
    expect(screen.queryByText(/Caduca pronto:/)).not.toBeInTheDocument();
  });
});
