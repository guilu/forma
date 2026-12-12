import { describe, expect, it } from 'vitest';
import {
  formatConsumptionUnit,
  formatExpiringSoonList,
  formatExpiringSoonWhen,
  formatItemUseSlot,
  formatPantryConsumptionSource,
  formatPantryDeduction,
  formatPantryExpiry,
  formatPantrySubtitle,
  formatPlanCoverage,
  formatPlanGrams,
  formatPriceStaleness,
  formatUncoveredSlot,
  groupUncoveredItems,
  mealDisplayName,
  shortDayLabel,
  shortUnitLabel,
  splitProductName,
  suggestManualNameFromUncovered,
  unitLabel,
} from './shoppingDisplay';

describe('shortUnitLabel', () => {
  /* Solo se acortan las dos palabras largas: g, kg y L ya son abreviaturas, y
     el mismo valor escrito de dos formas sería peor que una palabra larga. */
  it('shortens only the units whose label is a word', () => {
    expect(shortUnitLabel('UD')).toBe('u');
    expect(shortUnitLabel('PAQUETE')).toBe('paq.');
    expect(shortUnitLabel('G')).toBe(unitLabel('G'));
    expect(shortUnitLabel('KG')).toBe(unitLabel('KG'));
    expect(shortUnitLabel('L')).toBe(unitLabel('L'));
  });

  it('falls back to the raw value for a unit the frontend does not know', () => {
    expect(shortUnitLabel('DOCENA')).toBe('DOCENA');
  });
});

describe('splitProductName', () => {
  it('takes the first word as the head and the rest as its qualifier', () => {
    expect(splitProductName('Atún claro al natural Hacendado')).toEqual({
      head: 'Atún',
      rest: 'claro al natural Hacendado',
    });
  });

  /* Un nombre de una palabra no tiene calificador, y una segunda línea vacía
     bajo él sería una fila más alta sin nada dentro. */
  it('leaves no qualifier for a single-word name', () => {
    expect(splitProductName('Avena')).toEqual({ head: 'Avena', rest: '' });
  });

  it('ignores the whitespace around a name', () => {
    expect(splitProductName('  Leche entera  ')).toEqual({ head: 'Leche', rest: 'entera' });
  });
});

describe('plan uses display helpers (#304)', () => {
  it('formats weekdays and meals into short Spanish labels with fallbacks', () => {
    expect(shortDayLabel('MONDAY')).toBe('Lun');
    expect(shortDayLabel('WEDNESDAY')).toBe('Mié');
    expect(shortDayLabel('SUNDAY')).toBe('Dom');
    expect(shortDayLabel('UNKNOWN')).toBe('UNKNOWN');

    expect(mealDisplayName('Comida', 'LUNCH')).toBe('Comida');
    expect(mealDisplayName('  ', 'PRE_WORKOUT')).toBe('Pre-entreno');
  });

  it('formats required grams vs purchased packages honestly', () => {
    expect(formatPlanGrams(2100)).toBe('2100 g');
    expect(formatPlanGrams(280.5)).toBe('280.5 g');

    expect(
      formatPlanCoverage({
        requiredGrams: 2100,
        quantity: 3,
        packageSize: '1 kg',
        unit: 'UD',
      }),
    ).toBe('2100 g pedidos · 3 × 1 kg');

    expect(
      formatPlanCoverage({
        requiredGrams: 1800,
        quantity: 2,
        packageSize: null,
        unit: 'KG',
      }),
    ).toBe('1800 g pedidos · 2 kg');

    expect(
      formatPlanCoverage({
        requiredGrams: 450,
        quantity: 1,
        packageSize: null,
        unit: 'UD',
      }),
    ).toBe('450 g pedidos');

    expect(
      formatPlanCoverage({
        requiredGrams: 500,
        quantity: 1,
        packageSize: 'kg',
        unit: 'UD',
        quantityCalculated: false,
      }),
    ).toBe('500 g pedidos');

    expect(
      formatPlanCoverage({
        requiredGrams: null,
        quantity: 1,
        packageSize: '1 kg',
        unit: 'UD',
      }),
    ).toBeNull();
  });

  it('formats a single plan use slot as Day · Meal · Grams', () => {
    expect(
      formatItemUseSlot({
        dayOfWeek: 'MONDAY',
        mealType: 'LUNCH',
        mealName: 'Comida',
        dishName: null,
        grams: 300,
      }),
    ).toBe('Lun · Comida · 300 g');
  });
});

describe('uncovered meals display helpers (#305)', () => {
  it('formats day and meal slot as Day · Meal', () => {
    expect(
      formatUncoveredSlot({
        dayOfWeek: 'SUNDAY',
        mealType: 'LUNCH',
        mealName: 'Comida',
      }),
    ).toBe('Dom · Comida');
  });

  it('groups repeated identical notices while keeping distinct reasons or texts separate', () => {
    const groups = groupUncoveredItems([
      {
        dayOfWeek: 'MONDAY',
        mealType: 'SNACK',
        mealName: 'Merienda',
        reason: 'INSTRUCTIONS_WITH_ITEMS',
        text: 'Con una pieza de fruta. El Excel no dice cuál.',
      },
      {
        dayOfWeek: 'TUESDAY',
        mealType: 'MID_MORNING',
        mealName: 'Media mañana',
        reason: 'INSTRUCTIONS_WITH_ITEMS',
        text: 'Con una pieza de fruta. El Excel no dice cuál.',
      },
      {
        dayOfWeek: 'SUNDAY',
        mealType: 'LUNCH',
        mealName: 'Comida',
        reason: 'INSTRUCTIONS_ONLY',
        text: 'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
      },
      {
        dayOfWeek: 'SUNDAY',
        mealType: 'DINNER',
        mealName: 'Cena',
        reason: 'UNRESOLVED',
        text: 'Receta no encontrada: guiso-borrado',
      },
    ]);

    expect(groups).toHaveLength(3);
    expect(groups[0]?.entries).toHaveLength(2);
    expect(groups[0]?.slots).toEqual(['Lun · Merienda', 'Mar · Media mañana']);
    expect(groups[0]?.coveredManually).toBe(false);
    expect(groups[1]?.slots).toEqual(['Dom · Comida']);
    expect(groups[2]?.reason).toBe('UNRESOLVED');
    expect(groups[2]?.slots).toEqual(['Dom · Cena']);
  });

  it('propagates coveredManually and suggests concise editable names from uncovered text (#324)', () => {
    const groups = groupUncoveredItems([
      {
        dayOfWeek: 'MONDAY',
        mealType: 'SNACK',
        mealName: 'Merienda',
        reason: 'INSTRUCTIONS_WITH_ITEMS',
        text: 'Con una pieza de fruta. El Excel no dice cuál.',
        coveredManually: true,
      },
    ]);
    expect(groups[0]?.coveredManually).toBe(true);

    expect(suggestManualNameFromUncovered('Con una pieza de fruta. El Excel no dice cuál.')).toBe(
      'Con una pieza de fruta',
    );
    expect(suggestManualNameFromUncovered('Alimento no encontrado: mango')).toBe('mango');
    expect(suggestManualNameFromUncovered('Fruta')).toBe('Fruta');
  });
});

describe('pantry and dual budget display helpers (#307)', () => {
  it('formats pantry deductions, covered coverage, expiry status, and consumption omissions', () => {
    expect(formatPantryDeduction(600)).toBe('600 g en despensa');
    expect(formatPantryDeduction(0)).toBeNull();
    expect(formatPantryDeduction(undefined)).toBeNull();

    expect(
      formatPlanCoverage({
        requiredGrams: 190,
        quantity: 0,
        packageSize: '1 kg',
        unit: 'UD',
        coveredByPantry: true,
      }),
    ).toBe('190 g pedidos · cubierto por la despensa');

    expect(formatPantryExpiry({ expiresOn: null, expired: false, nonPerishable: true })).toBe(
      'Sin caducidad',
    );
    expect(formatPantryExpiry({ expiresOn: null, expired: false, nonPerishable: false })).toBe(
      'Sin caducidad definida',
    );
    expect(
      formatPantryExpiry({
        expiresOn: '2026-07-16',
        expired: false,
        expiringSoon: false,
        daysUntilExpiry: 5,
        nonPerishable: false,
      }),
    ).toMatch(/^Caduca el /);
    expect(
      formatPantryExpiry({
        expiresOn: '2026-07-14',
        expired: false,
        expiringSoon: true,
        daysUntilExpiry: 1,
        nonPerishable: false,
      }),
    ).toMatch(/^Caduca mañana \(/);
    expect(
      formatPantryExpiry({
        expiresOn: '2026-07-16',
        expired: false,
        expiringSoon: true,
        daysUntilExpiry: 2,
        nonPerishable: false,
      }),
    ).toMatch(/^Caduca el jueves \(/);
    expect(
      formatPantryExpiry({ expiresOn: '2026-07-11', expired: true, nonPerishable: false }),
    ).toMatch(/^Caducado, ya no se descuenta \(/);

    expect(formatExpiringSoonWhen({ expiresOn: null, daysUntilExpiry: null })).toBeNull();
    expect(formatExpiringSoonWhen({ expiresOn: '2026-07-13', daysUntilExpiry: 0 })).toBe('hoy');
    expect(formatExpiringSoonWhen({ expiresOn: '2026-07-14', daysUntilExpiry: 1 })).toBe('mañana');
    expect(formatExpiringSoonWhen({ expiresOn: '2026-07-16', daysUntilExpiry: 2 })).toBe('jueves');
    expect(
      formatExpiringSoonList([
        { foodName: 'Pollo', expiresOn: '2026-07-14', daysUntilExpiry: 1 },
        { foodName: 'Yogur', expiresOn: '2026-07-16', daysUntilExpiry: 2 },
      ]),
    ).toBe('Pollo (mañana), Yogur (jueves)');

    expect(formatConsumptionUnit(0)).toBe('coste real del plan semanal');
    expect(formatConsumptionUnit(1)).toBe('coste del plan · omite 1 sin dato');
    expect(formatConsumptionUnit(3)).toBe('coste del plan · omite 3 sin dato');
  });

  it('formats pantry consumption source labels and help subtitle (#325)', () => {
    expect(formatPantryConsumptionSource('DIARY')).toBe('según tu diario');
    expect(formatPantryConsumptionSource('PLAN')).toBe('según el plan');
    expect(formatPantryConsumptionSource('MIXED')).toBe('según tu diario y el plan');
    expect(formatPantryConsumptionSource(null)).toBeNull();
    expect(formatPantryConsumptionSource(undefined)).toBeNull();

    expect(formatPantrySubtitle([])).toContain('según tu diario');
    expect(formatPantrySubtitle([])).toContain('según el plan');
    expect(formatPantrySubtitle([{ source: 'AUTO', consumptionSource: 'DIARY' }])).toContain(
      'sale según tu diario.',
    );
    expect(formatPantrySubtitle([{ source: 'AUTO', consumptionSource: 'PLAN' }])).toContain(
      'sale según el plan.',
    );
    expect(
      formatPantrySubtitle([
        { source: 'AUTO', consumptionSource: 'DIARY' },
        { source: 'AUTO', consumptionSource: 'PLAN' },
      ]),
    ).toContain('sale según tu diario y el plan.');
    expect(formatPantrySubtitle([{ source: 'AUTO', consumptionSource: 'MIXED' }])).toContain(
      'sale según tu diario y el plan.',
    );
  });
});

describe('price staleness display helper (#318)', () => {
  it('formats stale price age, unsynced store prices, and hides fresh or unpriced items', () => {
    expect(
      formatPriceStaleness({ estimatedCostEur: 2.65, priceStale: true, priceAgeDays: 12 }),
    ).toBe('Precio de hace 12 días');
    expect(
      formatPriceStaleness({ estimatedCostEur: 2.65, priceStale: true, priceAgeDays: 1 }),
    ).toBe('Precio de hace 1 día');
    expect(
      formatPriceStaleness({ estimatedCostEur: 2.65, priceStale: true, priceAgeDays: null }),
    ).toBe('Precio sin sincronizar');
    expect(
      formatPriceStaleness({ estimatedCostEur: 2.65, priceStale: false, priceAgeDays: 2 }),
    ).toBeNull();
    expect(
      formatPriceStaleness({ estimatedCostEur: null, priceStale: true, priceAgeDays: 20 }),
    ).toBeNull();
  });
});
