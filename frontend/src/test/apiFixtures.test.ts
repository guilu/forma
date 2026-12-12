import { describe, expect, it } from 'vitest';
import { fixtureFor } from '../../e2e/apiFixtures';

/**
 * Regression guard for `e2e/apiFixtures.ts`.
 *
 * <p>The note at the top of that file warns that an unmatched/wrong-shaped
 * fixture is a *successful* response of the wrong shape: it passes `fetch`,
 * then throws (or renders `NaN`) the moment the page reads a field the
 * fixture never supplied. That failure mode is invisible to a human clicking
 * through `npm run dev:fixtures` unless they know to look for it, and
 * invisible to the type checker too — fixtures are `unknown` until a real
 * request parses them.
 *
 * <p>This file is the check that would have caught it: one entry per route a
 * page actually reads fields off of, asserting the fixture carries every
 * field that consumer needs. Adding a new consumer, or a new field an
 * existing consumer starts reading, means adding/extending a row below —
 * cheaper than tracing a `NaN €` back to a fixture by hand.
 */

type Route = {
  readonly path: string;
  readonly assert: (body: unknown) => void;
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

function expectFields(record: Record<string, unknown>, fields: readonly string[], context: string) {
  for (const field of fields) {
    expect(
      Object.prototype.hasOwnProperty.call(record, field),
      `${context} is missing "${field}"`,
    ).toBe(true);
    expect(record[field], `${context}.${field} must not be undefined`).not.toBeUndefined();
  }
}

const ROUTES: readonly Route[] = [
  {
    // src/api/plans.ts `listPlans()` expects a bare array (NutritionPlan[]),
    // not `{ plans: [...] }` — unlike /api/v1/goals, which really is wrapped.
    path: '/api/v1/nutrition/plans',
    assert(body) {
      expect(Array.isArray(body), 'listPlans() expects a bare array (src/api/plans.ts)').toBe(true);
      const plans = body as unknown[];
      expect(
        plans.length,
        'an empty plans fixture only exercises the empty state, never the real list layout',
      ).toBeGreaterThan(0);
      for (const plan of plans) {
        expect(isRecord(plan), 'each plan must be an object').toBe(true);
        expectFields(
          plan as Record<string, unknown>,
          ['id', 'name', 'status', 'active', 'targets', 'generation', 'days'],
          'NutritionPlan',
        );
      }
    },
  },
  {
    path: '/api/v1/shopping/list',
    assert(body) {
      expect(isRecord(body), 'ShoppingList must be an object').toBe(true);
      const list = body as Record<string, unknown>;
      expectFields(
        list,
        [
          'weekStartDate',
          'status',
          'items',
          'budget',
          'generatedAt',
          'source',
          'sourcePlanId',
          'sourcePlanName',
          'stale',
          'uncovered',
        ],
        'ShoppingList',
      );
      expect(isRecord(list.budget), 'ShoppingList.budget must be an object').toBe(true);
      // ShoppingPage.tsx reads budget.weeklyEur and weeklyConsumptionEur directly (#307).
      expectFields(
        list.budget as Record<string, unknown>,
        ['weeklyEur', 'monthlyEur', 'weeklyConsumptionEur', 'consumptionOmittedItems'],
        'ShoppingList.budget',
      );
      expect(Array.isArray(list.items), 'ShoppingList.items must be an array').toBe(true);
      const items = list.items as unknown[];
      expect(
        items.length,
        'an empty items fixture never exercises the real table layout',
      ).toBeGreaterThan(0);
      let itemsWithUses = 0;
      let uncalculatedItems = 0;
      let discountedItems = 0;
      let coveredItems = 0;
      let stalePriceItems = 0;
      let unavailableItems = 0;
      let manualFreeTextItems = 0;
      let manualCatalogItems = 0;
      for (const item of items) {
        expect(isRecord(item), 'each shopping item must be an object').toBe(true);
        const record = item as Record<string, unknown>;
        // Every field ShoppingPage.tsx reads off a ShoppingItem (src/api/shopping.ts):
        // category (grouping/tabs), estimatedCostEur (price cell), catalogued
        // (quantity stepper + edit button gating), requiredGrams + uses (#304),
        // quantityCalculated (#306), foodId + pantryDeductedGrams + coveredByPantry (#307),
        // priceSyncedAt + priceAgeDays + priceStale + productAvailable (#318).
        expectFields(
          record,
          [
            'id',
            'productId',
            'productName',
            'category',
            'quantity',
            'catalogued',
            'unit',
            'servings',
            'estimatedCostEur',
            'checked',
            'requiredGrams',
            'uses',
            'quantityCalculated',
            'foodId',
            'pantryDeductedGrams',
            'coveredByPantry',
            'priceSyncedAt',
            'priceAgeDays',
            'priceStale',
            'productAvailable',
            'origin',
          ],
          'ShoppingItem',
        );
        expect(
          typeof record.quantityCalculated,
          'ShoppingItem.quantityCalculated must be a boolean',
        ).toBe('boolean');
        expect(
          typeof record.pantryDeductedGrams,
          'ShoppingItem.pantryDeductedGrams must be a number',
        ).toBe('number');
        expect(
          typeof record.coveredByPantry,
          'ShoppingItem.coveredByPantry must be a boolean',
        ).toBe('boolean');
        expect(typeof record.priceStale, 'ShoppingItem.priceStale must be a boolean').toBe(
          'boolean',
        );
        expect(
          typeof record.productAvailable,
          'ShoppingItem.productAvailable must be a boolean',
        ).toBe('boolean');
        expect(['PLAN', 'MANUAL'], 'ShoppingItem.origin must be PLAN or MANUAL').toContain(
          record.origin,
        );
        if (record.origin === 'MANUAL') {
          if (record.productId === null) manualFreeTextItems += 1;
          else manualCatalogItems += 1;
        }
        if (record.priceStale === true && record.priceAgeDays !== null) {
          stalePriceItems += 1;
        }
        if (record.productAvailable === false) {
          unavailableItems += 1;
        }
        if (record.quantityCalculated === false) {
          uncalculatedItems += 1;
        }
        if (record.coveredByPantry === true) {
          coveredItems += 1;
          expect(record.quantity, 'coveredByPantry items must have quantity 0').toBe(0);
        } else if ((record.pantryDeductedGrams as number) > 0) {
          discountedItems += 1;
        }
        expect(Array.isArray(record.uses), 'ShoppingItem.uses must be an array').toBe(true);
        const uses = record.uses as unknown[];
        if (uses.length > 0) {
          itemsWithUses += 1;
          let sumGrams = 0;
          for (const use of uses) {
            expect(isRecord(use), 'each shopping item use must be an object').toBe(true);
            const useRecord = use as Record<string, unknown>;
            expectFields(
              useRecord,
              ['dayOfWeek', 'mealType', 'mealName', 'dishName', 'grams'],
              'ShoppingItemUse',
            );
            expect(typeof useRecord.grams, 'ShoppingItemUse.grams must be a number').toBe('number');
            sumGrams += useRecord.grams as number;
          }
          expect(record.requiredGrams, 'requiredGrams must match sum of uses').toBeCloseTo(
            sumGrams,
            1,
          );
        }
      }
      expect(
        itemsWithUses,
        'at least one fixture item must carry plan uses so the UI disclosure is exercised',
      ).toBeGreaterThan(0);
      expect(
        uncalculatedItems,
        'at least one fixture item must have quantityCalculated: false so the uncalculated badge is exercised',
      ).toBeGreaterThan(0);
      expect(
        discountedItems,
        'at least one fixture item must show a partial pantry deduction (#307)',
      ).toBeGreaterThan(0);
      expect(
        coveredItems,
        'at least one fixture item must be fully covered by the pantry (#307)',
      ).toBeGreaterThan(0);
      expect(
        stalePriceItems,
        'at least one fixture item must carry a stale price age (#318)',
      ).toBeGreaterThan(0);
      expect(
        unavailableItems,
        'at least one fixture item must be marked unavailable (#318)',
      ).toBeGreaterThan(0);
      expect(
        manualFreeTextItems,
        'at least one fixture item must be a free-text manual item (#324)',
      ).toBeGreaterThan(0);
      expect(
        manualCatalogItems,
        'at least one fixture item must be a catalog-backed manual item (#324)',
      ).toBeGreaterThan(0);

      expect(Array.isArray(list.uncovered), 'ShoppingList.uncovered must be an array').toBe(true);
      const uncovered = list.uncovered as unknown[];
      expect(
        uncovered.length,
        'at least one uncovered meal must be present in the shopping fixture so the notice UI is exercised',
      ).toBeGreaterThan(0);
      const validReasons = new Set(['INSTRUCTIONS_ONLY', 'INSTRUCTIONS_WITH_ITEMS', 'UNRESOLVED']);
      let coveredManuallyCount = 0;
      let uncoveredPendingCount = 0;
      for (const entry of uncovered) {
        expect(isRecord(entry), 'each uncovered entry must be an object').toBe(true);
        const record = entry as Record<string, unknown>;
        expectFields(
          record,
          ['dayOfWeek', 'mealType', 'mealName', 'reason', 'text', 'coveredManually'],
          'ShoppingUncoveredItem',
        );
        expect(
          typeof record.coveredManually,
          'ShoppingUncoveredItem.coveredManually must be a boolean',
        ).toBe('boolean');
        if (record.coveredManually === true) coveredManuallyCount += 1;
        else uncoveredPendingCount += 1;
        expect(
          validReasons.has(String(record.reason)),
          `ShoppingUncoveredItem.reason must be known, got ${String(record.reason)}`,
        ).toBe(true);
        expect(typeof record.text, 'ShoppingUncoveredItem.text must be a string').toBe('string');
        expect((record.text as string).trim().length).toBeGreaterThan(0);
      }
      expect(
        coveredManuallyCount,
        'at least one uncovered entry must be coveredManually: true (#324)',
      ).toBeGreaterThan(0);
      expect(
        uncoveredPendingCount,
        'at least one uncovered entry must be coveredManually: false (#324)',
      ).toBeGreaterThan(0);
    },
  },
  {
    path: '/api/v1/shopping/pantry',
    assert(body) {
      expect(Array.isArray(body), 'listPantryItems() expects an array').toBe(true);
      const entries = body as unknown[];
      expect(entries.length, 'pantry fixture must not be empty').toBeGreaterThan(0);
      let expiringSoonCount = 0;
      let expiredCount = 0;
      let nonPerishableCount = 0;
      let diarySourceCount = 0;
      let planSourceCount = 0;
      const validConsumptionSources = new Set(['DIARY', 'PLAN', 'MIXED']);
      for (const entry of entries) {
        expect(isRecord(entry), 'each pantry entry must be an object').toBe(true);
        const record = entry as Record<string, unknown>;
        expectFields(
          record,
          [
            'id',
            'foodId',
            'foodName',
            'grams',
            'addedOn',
            'expiresOn',
            'expired',
            'expiringSoon',
            'daysUntilExpiry',
            'source',
            'consumptionSource',
            'shelfLifeDays',
            'nonPerishable',
          ],
          'PantryItem',
        );
        expect(typeof record.expiringSoon, 'PantryItem.expiringSoon must be a boolean').toBe(
          'boolean',
        );
        if (record.source === 'MANUAL') {
          expect(
            record.consumptionSource,
            'manual pantry entries must carry consumptionSource: null (#325)',
          ).toBeNull();
        } else if (record.consumptionSource !== null) {
          expect(
            validConsumptionSources.has(String(record.consumptionSource)),
            `PantryItem.consumptionSource must be DIARY, PLAN, MIXED or null, got ${String(record.consumptionSource)}`,
          ).toBe(true);
          if (record.consumptionSource === 'DIARY') diarySourceCount += 1;
          if (record.consumptionSource === 'PLAN') planSourceCount += 1;
        }
        if (record.expiringSoon === true) expiringSoonCount += 1;
        if (record.expired === true) expiredCount += 1;
        if (record.expiresOn === null) nonPerishableCount += 1;
      }
      expect(
        expiringSoonCount,
        'pantry fixture must include at least one expiring-soon item (#326)',
      ).toBeGreaterThan(0);
      expect(
        expiredCount,
        'pantry fixture must include at least one expired item (#326)',
      ).toBeGreaterThan(0);
      expect(
        nonPerishableCount,
        'pantry fixture must include at least one non-perishable item (#326)',
      ).toBeGreaterThan(0);
      expect(
        diarySourceCount,
        'pantry fixture must include at least one DIARY consumptionSource item (#325)',
      ).toBeGreaterThan(0);
      expect(
        planSourceCount,
        'pantry fixture must include at least one PLAN consumptionSource item (#325)',
      ).toBeGreaterThan(0);
    },
  },
  {
    path: '/api/v1/shopping/pantry/expiring-soon',
    assert(body) {
      expect(Array.isArray(body), 'listExpiringSoonPantryItems() expects an array').toBe(true);
      const entries = body as unknown[];
      expect(entries.length, 'expiring-soon fixture must not be empty (#326)').toBeGreaterThan(0);
      let previousExpiry = '';
      for (const entry of entries) {
        expect(isRecord(entry), 'each expiring-soon entry must be an object').toBe(true);
        const record = entry as Record<string, unknown>;
        expectFields(
          record,
          ['id', 'foodId', 'foodName', 'expiresOn', 'expired', 'expiringSoon', 'daysUntilExpiry'],
          'ExpiringPantryItem',
        );
        expect(record.expired, 'expiring-soon must exclude expired items').toBe(false);
        expect(record.expiringSoon, 'expiring-soon items must carry expiringSoon=true').toBe(true);
        expect(typeof record.expiresOn, 'expiring-soon must exclude items without expiry').toBe(
          'string',
        );
        const expiry = record.expiresOn as string;
        if (previousExpiry) {
          expect(expiry >= previousExpiry, 'expiring-soon must be ordered by expiresOn asc').toBe(
            true,
          );
        }
        previousExpiry = expiry;
      }
    },
  },
  {
    path: '/api/v1/stores',
    assert(body) {
      expect(Array.isArray(body), 'listStores() expects an array').toBe(true);
      const stores = body as unknown[];
      expect(stores.length, 'stores fixture must not be empty').toBeGreaterThan(0);
      for (const store of stores) {
        expect(isRecord(store), 'each store must be an object').toBe(true);
        expectFields(
          store as Record<string, unknown>,
          ['id', 'name', 'sortOrder', 'enabled'],
          'Store',
        );
      }
    },
  },
  {
    path: '/api/v1/store-products',
    assert(body) {
      expect(Array.isArray(body), 'listStoreProducts() expects an array').toBe(true);
      const products = body as unknown[];
      expect(products.length, 'store products fixture must not be empty').toBeGreaterThan(0);
      let synced = 0;
      let unsynced = 0;
      let manual = 0;
      for (const product of products) {
        expect(isRecord(product), 'each store product must be an object').toBe(true);
        const record = product as Record<string, unknown>;
        expectFields(
          record,
          ['id', 'store', 'name', 'category', 'externalId', 'available', 'lastSyncedAt'],
          'StoreProduct',
        );
        if (record.lastSyncedAt !== null) synced += 1;
        else if (record.externalId !== null) unsynced += 1;
        else manual += 1;
      }
      expect(synced, 'store products fixture should include a synced row').toBeGreaterThan(0);
      expect(unsynced, 'store products fixture should include an unsynced row').toBeGreaterThan(0);
      expect(manual, 'store products fixture should include a manual row (#330)').toBeGreaterThan(
        0,
      );
    },
  },
  {
    path: '/api/v1/store-products/refresh',
    assert(body) {
      expect(isRecord(body), 'refresh status must be an object').toBe(true);
      expectFields(
        body as Record<string, unknown>,
        [
          'status',
          'candidates',
          'processed',
          'refreshed',
          'unavailable',
          'failed',
          'startedAt',
          'finishedAt',
        ],
        'StorePriceRefreshStatus',
      );
    },
  },
];

describe('e2e/apiFixtures.ts contract', () => {
  it.each(ROUTES.map((route) => [route.path, route] as const))(
    '%s matches the real API shape',
    (path, route) => {
      const response = fixtureFor(path);
      expect(response.status, `${path} has no fixture (fixtureFor() 404d)`).toBe(200);
      route.assert(response.body);
    },
  );
  it('POST /api/v1/shopping/list/items returns 201 with the shopping list shape (#324)', () => {
    const response = fixtureFor('/api/v1/shopping/list/items', 'POST');
    expect(response.status).toBe(201);
    expect(isRecord(response.body)).toBe(true);
    expectFields(
      response.body as Record<string, unknown>,
      ['items', 'budget', 'uncovered'],
      'POST manual item',
    );
  });
});
