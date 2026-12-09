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
      // ShoppingPage.tsx reads budget.weeklyEur directly (src/api/shopping.ts ShoppingBudget).
      expectFields(
        list.budget as Record<string, unknown>,
        ['weeklyEur', 'monthlyEur'],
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
      for (const item of items) {
        expect(isRecord(item), 'each shopping item must be an object').toBe(true);
        const record = item as Record<string, unknown>;
        // Every field ShoppingPage.tsx reads off a ShoppingItem (src/api/shopping.ts):
        // category (grouping/tabs), estimatedCostEur (price cell), catalogued
        // (quantity stepper + edit button gating), requiredGrams + uses (#304),
        // quantityCalculated (#306) plus the rest of the contract.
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
          ],
          'ShoppingItem',
        );
        expect(
          typeof record.quantityCalculated,
          'ShoppingItem.quantityCalculated must be a boolean',
        ).toBe('boolean');
        if (record.quantityCalculated === false) {
          uncalculatedItems += 1;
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

      expect(Array.isArray(list.uncovered), 'ShoppingList.uncovered must be an array').toBe(true);
      const uncovered = list.uncovered as unknown[];
      expect(
        uncovered.length,
        'at least one uncovered meal must be present in the shopping fixture so the notice UI is exercised',
      ).toBeGreaterThan(0);
      const validReasons = new Set(['INSTRUCTIONS_ONLY', 'INSTRUCTIONS_WITH_ITEMS', 'UNRESOLVED']);
      for (const entry of uncovered) {
        expect(isRecord(entry), 'each uncovered entry must be an object').toBe(true);
        const record = entry as Record<string, unknown>;
        expectFields(
          record,
          ['dayOfWeek', 'mealType', 'mealName', 'reason', 'text'],
          'ShoppingUncoveredItem',
        );
        expect(
          validReasons.has(String(record.reason)),
          `ShoppingUncoveredItem.reason must be known, got ${String(record.reason)}`,
        ).toBe(true);
        expect(typeof record.text, 'ShoppingUncoveredItem.text must be a string').toBe('string');
        expect((record.text as string).trim().length).toBeGreaterThan(0);
      }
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
});
