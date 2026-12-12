/**
 * The whole API as fixtures, so the app can be driven with no backend running.
 *
 * <p>Two consumers, one set of data: `stubApi` intercepts requests in the
 * Playwright browser for the layout checks and the playground, and the dev
 * server's `devApiFixtures` plugin answers the same paths over HTTP so the
 * signed-in app is browsable from `npm run dev:fixtures` in an ordinary
 * browser, at any window size. Neither owns the fixtures; both ask this module.
 *
 * <p>Only the shape matters here: these checks assert geometry and computed
 * style, so a fixture needs to be *plausible and stable*, not correct. What it
 * must not be is empty — an empty dashboard is all empty states, which is
 * precisely the layout that never breaks. Several measurements over several
 * days is what puts a real chart, long labels and a full card grid on screen.
 *
 * <p>Anything not matched below resolves to an empty object, so a widget whose
 * endpoint nobody thought to stub renders its own error or empty state instead
 * of hanging the page on a pending request.
 */

/**
 * Dated relative to the run, one per day ending yesterday — not on fixed dates.
 * The dashboard's trend card windows on the last 30 days, so a fixture pinned to
 * July would quietly fall out of that window as real time passed and the chart
 * would stop rendering, failing checks that have nothing to do with dates.
 */
const daysAgo = (days: number): string => {
  const date = new Date();
  date.setUTCDate(date.getUTCDate() - days);
  date.setUTCHours(7, 30, 0, 0);
  return date.toISOString();
};

const priceMeta = (
  ageDays: number | null,
  stale: boolean,
  available = true,
  origin: 'PLAN' | 'MANUAL' = 'PLAN',
) => ({
  priceSyncedAt: ageDays === null ? null : daysAgo(ageDays),
  priceAgeDays: ageDays,
  priceStale: stale,
  productAvailable: available,
  origin,
});

const manualShoppingItem = (
  id: string,
  productName: string,
  quantity: number,
  extra: Record<string, unknown> = {},
) => ({
  id,
  productId: null,
  productName,
  category: 'OTROS',
  quantity,
  catalogued: false,
  unit: 'UD',
  servings: null,
  packageSize: null,
  estimatedCostEur: null,
  checked: false,
  requiredGrams: null,
  quantityCalculated: true,
  foodId: null,
  pantryDeductedGrams: 0,
  coveredByPantry: false,
  uses: [],
  ...priceMeta(null, false, true, 'MANUAL'),
  ...extra,
});

const STORES = [
  { id: 'MERCADONA', name: 'Mercadona', sortOrder: 1, enabled: true },
  { id: 'OTRAS', name: 'Otras', sortOrder: 99, enabled: true },
];

const catalogStoreProduct = (
  id: string,
  store: string,
  name: string,
  category: string,
  priceEur: number,
  packageSize: string,
  extra: Record<string, unknown> = {},
) => ({
  id,
  store,
  name,
  foodId: null,
  packageSize,
  priceEur,
  url: null,
  category,
  notes: null,
  externalId: null,
  imageUrl: null,
  storeCategoryId: null,
  ean: null,
  packageAmount: null,
  packageUnit: null,
  available: true,
  lastSyncedAt: null,
  brand: null,
  ...extra,
});

const STORE_PRODUCTS = [
  catalogStoreProduct(
    'mercadona-fresh-cheese',
    'MERCADONA',
    'Queso fresco batido desnatado 0% MG Hacendado',
    'LACTEOS_Y_HUEVOS',
    1.1,
    'Tarrina 500 g',
    {
      foodId: 'fresh-cheese',
      externalId: '51071',
      url: 'https://tienda.mercadona.es/product/51071',
      imageUrl: 'https://prod-mercadona.imgix.net/images/fresh-cheese.jpg',
      lastSyncedAt: daysAgo(2),
    },
  ),
  catalogStoreProduct(
    'mercadona-4740',
    'MERCADONA',
    'Aceite de oliva virgen extra Hacendado',
    'GRASAS_Y_ACEITES',
    4.8,
    'Botella 1 L',
    {
      foodId: 'olive-oil',
      externalId: '4740',
      url: 'https://tienda.mercadona.es/product/4740',
      imageUrl: 'https://prod-mercadona.imgix.net/images/olive-oil.jpg',
    },
  ),
  catalogStoreProduct(
    'mercadona-vegetables',
    'MERCADONA',
    'Menestra de verduras Hacendado ultracongelada',
    'FRUTAS_Y_VERDURAS',
    1.75,
    'Paquete 1 kg',
    {
      foodId: 'vegetables',
      externalId: '52534',
      url: 'https://tienda.mercadona.es/product/52534',
      imageUrl: 'https://prod-mercadona.imgix.net/images/vegetables.jpg',
      available: false,
      lastSyncedAt: daysAgo(1),
    },
  ),
  catalogStoreProduct(
    'mercadona-whey-protein',
    'OTRAS',
    'Whey proteína',
    'PROTEINAS',
    22.0,
    '1 kg',
    { foodId: 'whey-protein' },
  ),
];

const STORE_REFRESH_IDLE = {
  status: 'IDLE',
  candidates: 0,
  processed: 0,
  refreshed: 0,
  unavailable: 0,
  failed: 0,
  startedAt: null,
  finishedAt: null,
};

const MEASUREMENTS = [
  { measuredAt: daysAgo(1), weightKg: 74.0, bodyFatPercentage: 15.0, bmi: 22.5 },
  { measuredAt: daysAgo(2), weightKg: 73.8, bodyFatPercentage: 15.1, bmi: 22.4 },
  { measuredAt: daysAgo(3), weightKg: 73.7, bodyFatPercentage: 15.3, bmi: 22.4 },
  { measuredAt: daysAgo(4), weightKg: 73.4, bodyFatPercentage: 15.6, bmi: 22.3 },
  { measuredAt: daysAgo(5), weightKg: 73.3, bodyFatPercentage: 15.4, bmi: 22.3 },
  { measuredAt: daysAgo(6), weightKg: 73.3, bodyFatPercentage: 15.9, bmi: 22.3 },
  { measuredAt: daysAgo(7), weightKg: 73.0, bodyFatPercentage: 16.0, bmi: 22.2 },
].map((m, index) => ({
  ...m,
  // The list endpoint carries the stored row's id (FOR-187); the delete action
  // in the history table is disabled without it.
  id: `00000000-0000-4000-8000-00000000000${index}`,
  source: 'MANUAL',
  fatMassKg: Number((m.weightKg * (m.bodyFatPercentage / 100)).toFixed(1)),
  leanMassKg: Number((m.weightKg * (1 - m.bodyFatPercentage / 100)).toFixed(1)),
}));

/**
 * A day of the plan.
 *
 * <p>`totals` and `targetComparison` are not optional decoration: the API has returned them since
 * FOR-105 and the page reads them. A fixture missing them is a *successful* response of the wrong
 * shape, which is precisely the failure the note on `stubApi` warns about — reading a field off it
 * throws and takes the whole page down, h1 and all.
 */
const NUTRITION_DAY = {
  type: 'running',
  // Ejercita el bloque de nota del día en la sección de comidas (FOR-728 D8).
  notes: 'Running 4-5 km',
  targets: { calories: 2300, proteinG: 160, carbsG: 250, fatG: 70 },
  totals: { calories: 2010, proteinG: 148, carbsG: 232, fatG: 61 },
  targetComparison: {
    caloriesReached: false,
    proteinReached: false,
    carbsReached: false,
    fatReached: false,
  },
  meals: [
    {
      // Sin `id` el contador de "completadas" no podía casar esta comida con
      // `NUTRITION_CONSUMPTION.plannedMeals` y se quedaba siempre en cero bajo
      // fixtures (FOR-728, bug preexistente). Comparte id con `plannedMeals[0]`.
      id: 'm1',
      mealType: 'BREAKFAST',
      name: 'Desayuno',
      preferredTime: '08:00',
      optional: false,
      instructions: 'avena remojada la noche anterior, sin azúcar añadido',
      totals: { calories: 520, proteinG: 34.5, carbsG: 76, fatG: 7.9 },
      // Tres grupos distintos, para que la tarjeta dibuje su mosaico de tres glifos.
      items: [
        { food: 'Avena', quantityG: 80, preparationNotes: 'con canela', foodGroup: 'CARBOHIDRATO' },
        { food: 'Plátano', quantityG: 120, foodGroup: 'FRUTA' },
        { food: 'Whey proteína', quantityG: 30, foodGroup: 'PROTEINA' },
      ],
    },
    {
      id: 'm2',
      mealType: 'LUNCH',
      name: 'Comida',
      preferredTime: '14:00',
      optional: false,
      totals: { calories: 700, proteinG: 70, carbsG: 80, fatG: 10.5 },
      // Un ítem sin resolver: el catálogo perdió el alimento, pero el resto del
      // día se sigue mostrando (FOR-728 D5).
      items: [
        { food: 'Pollo', quantityG: 200, foodGroup: 'PROTEINA' },
        { food: 'Arroz', quantityG: 100, foodGroup: 'CARBOHIDRATO' },
        { food: 'Verdura variada', quantityG: 300, foodGroup: 'VERDURA' },
        { food: 'lost-food-id', quantityG: 0, unresolved: 'lost-food-id' },
      ],
    },
  ],
};

const JOURNAL_ENTRY = {
  id: '00000000-0000-4000-8000-0000000000e1',
  mealType: 'BREAKFAST',
  name: 'Avena',
  kcal: 296,
  editable: true,
  foodItemId: 'oats',
  grams: 80,
  proteinG: 10.4,
  carbsG: 48,
  fatG: 5.6,
};

/** What has been eaten today (FOR-127/FOR-134), read by the meal log and the key-nutrient card. */
const NUTRITION_CONSUMPTION = {
  date: '2026-08-04',
  dayType: 'RUNNING',
  consumed: { kcal: 626, proteinG: 72.4, carbsG: 48, fatG: 12.8 },
  // Two known and two unknown, so the screen's «Sin datos» path is exercised rather than assumed.
  keyNutrients: { fiberG: 8.5, sugarsG: null, sodiumMg: 320, saturatedFatG: null },
  target: { kcal: 2300, proteinG: 160, carbsG: 250, fatG: 70 },
  comparison: {
    caloriesReached: false,
    proteinReached: false,
    carbsReached: false,
    fatReached: false,
  },
  entries: [JOURNAL_ENTRY],
  plannedMeals: [
    { id: 'm1', mealType: 'BREAKFAST', name: 'Desayuno', optional: false, state: 'EATEN' },
    { id: 'm2', mealType: 'LUNCH', name: 'Comida', optional: false, state: 'PENDING' },
  ],
};

/**
 * The caller's plans (V53/V54), headers only — mirrors
 * `NutritionPlanResponse.summary()` (backend/.../delivery/plan), which the
 * list endpoint returns: `days: []`, since the list never resolves a plan's
 * days against the catalog (`PlansPage.tsx` fetches one plan's days only when
 * it is opened). One ACTIVE plan and one DRAFT, so both `Badge` tones and the
 * "Seguir este" action (hidden on the active plan only) render.
 */
const NUTRITION_PLANS = [
  {
    id: '00000000-0000-4000-8000-0000000000a1',
    name: 'Recomposición 12 semanas',
    description: 'Corredor, dos días de fuerza. Ajuste -20% sobre mantenimiento.',
    objective: 'WEIGHT_LOSS',
    status: 'ACTIVE',
    active: true,
    startDate: '2026-07-06',
    endDate: '2026-09-28',
    targets: { kcalMin: 2200, kcalMax: 2400, proteinG: 160, carbsG: 250, fatG: 70 },
    generation: { by: 'AI', prompt: 'Plan de recomposición para corredor amateur', metadata: null },
    days: [],
  },
  {
    id: '00000000-0000-4000-8000-0000000000a2',
    name: 'Mantenimiento — borrador',
    description: 'Ajuste para la semana de descarga.',
    objective: null,
    status: 'DRAFT',
    active: false,
    startDate: null,
    endDate: null,
    targets: { kcalMin: null, kcalMax: null, proteinG: null, carbsG: null, fatG: null },
    generation: { by: 'HUMAN', prompt: null, metadata: null },
    days: [],
  },
];

/*
 * A week with something on most days, so the playground has an app to walk
 * through and the layout checks measure a card with real content in it. It used
 * to be `{ days: [] }`, which renders the "no plan at all" empty state on every
 * training screen.
 *
 * Session ids follow the backend's `DAY:KIND` shape, which is what the muscle
 * map below is keyed on.
 */
const TRAINING_WEEK = {
  days: [
    {
      dayOfWeek: 'MONDAY',
      rest: false,
      sessions: [
        {
          id: 'MONDAY:RUNNING',
          kind: 'RUNNING',
          bodyView: 'FRONT',
          title: 'Carrera · Rodaje suave',
          detail: '5.0 km',
          status: 'COMPLETED',
        },
      ],
    },
    {
      dayOfWeek: 'TUESDAY',
      rest: false,
      sessions: [
        {
          id: 'TUESDAY:STRENGTH',
          kind: 'STRENGTH',
          bodyView: 'FRONT',
          title: 'Fuerza · Empuje',
          detail: '5 ejercicios',
          status: 'COMPLETED',
          workoutType: 'PUSH',
        },
      ],
    },
    {
      dayOfWeek: 'WEDNESDAY',
      rest: false,
      sessions: [
        {
          id: 'WEDNESDAY:RUNNING',
          kind: 'RUNNING',
          bodyView: 'FRONT',
          title: 'Carrera · Series',
          detail: '6 x 400 m',
          status: 'PLANNED',
        },
      ],
    },
    {
      dayOfWeek: 'THURSDAY',
      rest: false,
      sessions: [
        {
          id: 'THURSDAY:STRENGTH',
          kind: 'STRENGTH',
          bodyView: 'BACK',
          title: 'Fuerza · Tirón',
          detail: '5 ejercicios',
          status: 'PLANNED',
          workoutType: 'PULL',
        },
      ],
    },
    { dayOfWeek: 'FRIDAY', rest: true, sessions: [] },
    {
      dayOfWeek: 'SATURDAY',
      rest: false,
      sessions: [
        {
          id: 'SATURDAY:RUNNING',
          kind: 'RUNNING',
          bodyView: 'FRONT',
          title: 'Carrera · Tirada larga',
          detail: '12.0 km',
          status: 'PLANNED',
        },
      ],
    },
    {
      dayOfWeek: 'SUNDAY',
      rest: false,
      sessions: [
        {
          id: 'SUNDAY:STRENGTH',
          kind: 'STRENGTH',
          bodyView: 'FRONT',
          title: 'Fuerza · Pierna y core',
          detail: '5 ejercicios',
          status: 'PLANNED',
          workoutType: 'LEGS',
        },
      ],
    },
  ],
  planState: 'ACTIVE',
  planWeek: 5,
  planTotalWeeks: 16,
};

/*
 * Worked muscles per strength session, in the catalog's own vocabulary
 * (lowercase, accented Spanish) — the shape the real endpoint answers with.
 * Running and rest days have no entry: their map is legitimately empty.
 */
const MUSCLE_MAPS: Record<string, readonly { muscle: string; load: string }[]> = {
  'TUESDAY:STRENGTH': [
    { muscle: 'pecho', load: 'HIGH' },
    { muscle: 'tríceps', load: 'HIGH' },
    { muscle: 'hombro anterior', load: 'MEDIUM' },
    { muscle: 'core', load: 'LOW' },
  ],
  'THURSDAY:STRENGTH': [
    { muscle: 'dorsal', load: 'HIGH' },
    { muscle: 'bíceps', load: 'HIGH' },
    { muscle: 'romboides', load: 'MEDIUM' },
    { muscle: 'deltoides posterior', load: 'MEDIUM' },
    { muscle: 'trapecio', load: 'LOW' },
  ],
  'SUNDAY:STRENGTH': [
    { muscle: 'cuádriceps', load: 'HIGH' },
    { muscle: 'glúteo', load: 'HIGH' },
    { muscle: 'isquiotibiales', load: 'HIGH' },
    { muscle: 'gemelos', load: 'MEDIUM' },
    { muscle: 'core', load: 'MEDIUM' },
    { muscle: 'abdomen', load: 'LOW' },
  ],
};

/** Endpoint path → response body. Matched exactly on the pathname. */
// Las 7 piezas de fruta del plan activo (#305): una entrada por comida en la respuesta.
const FRUIT_TEXT = 'Con una pieza de fruta. El Excel no dice cuál.';
const FRUIT_MEALS: ReadonlyArray<readonly [string, string, string]> = [
  ['MONDAY', 'SNACK', 'Merienda'],
  ['TUESDAY', 'MID_MORNING', 'Media mañana'],
  ['WEDNESDAY', 'SNACK', 'Merienda'],
  ['THURSDAY', 'SNACK', 'Merienda'],
  ['FRIDAY', 'BREAKFAST', 'Desayuno'],
  ['SATURDAY', 'SNACK', 'Merienda'],
  ['SUNDAY', 'MID_MORNING', 'Media mañana'],
];

const isoDateOffset = (daysFromToday: number): string => {
  const date = new Date();
  date.setUTCDate(date.getUTCDate() + daysFromToday);
  return date.toISOString().slice(0, 10);
};

const pantryEntry = (
  id: string,
  foodId: string,
  foodName: string,
  grams: number,
  source: 'AUTO' | 'MANUAL',
  opts: {
    readonly addedOffset: number;
    readonly expiresOffset?: number | null;
    readonly consumptionSource?: 'DIARY' | 'PLAN' | 'MIXED' | null;
    readonly shelfLifeDays?: number | null;
    readonly nonPerishable?: boolean;
  },
) => {
  const daysUntilExpiry = opts.expiresOffset ?? null;
  const consumptionSource = source === 'MANUAL' ? null : (opts.consumptionSource ?? 'PLAN');
  return {
    id,
    foodId,
    foodName,
    grams,
    addedOn: isoDateOffset(opts.addedOffset),
    expiresOn: daysUntilExpiry === null ? null : isoDateOffset(daysUntilExpiry),
    expired: daysUntilExpiry !== null && daysUntilExpiry < 0,
    expiringSoon: daysUntilExpiry !== null && daysUntilExpiry >= 0 && daysUntilExpiry <= 3,
    daysUntilExpiry,
    source,
    consumptionSource,
    shelfLifeDays: opts.shelfLifeDays ?? null,
    nonPerishable: opts.nonPerishable ?? false,
  };
};

const PANTRY_ITEMS = [
  pantryEntry('pan-1', 'whey-protein', 'Whey proteína', 810, 'AUTO', {
    addedOffset: -7,
    consumptionSource: 'DIARY',
    nonPerishable: true,
  }),
  pantryEntry('pan-2', 'oats', 'Copos de avena', 600, 'MANUAL', {
    addedOffset: -3,
    nonPerishable: true,
  }),
  pantryEntry('pan-3', 'chicken-breast', 'Pechuga de pollo', 400, 'AUTO', {
    addedOffset: -2,
    expiresOffset: 1,
    consumptionSource: 'MIXED',
    shelfLifeDays: 3,
  }),
  pantryEntry('pan-4', 'fresh-cheese', 'Queso fresco batido 0%', 300, 'AUTO', {
    addedOffset: -8,
    expiresOffset: 2,
    consumptionSource: 'PLAN',
    shelfLifeDays: 10,
  }),
  pantryEntry('pan-5', 'salad', 'Ensalada preparada', 100, 'MANUAL', {
    addedOffset: -7,
    expiresOffset: -2,
    shelfLifeDays: 5,
  }),
];

const PANTRY_EXPIRING_SOON = PANTRY_ITEMS.filter((entry) => entry.expiringSoon).sort(
  (a, b) => (a.daysUntilExpiry ?? 0) - (b.daysUntilExpiry ?? 0),
);

const FIXTURES: ReadonlyArray<readonly [string, unknown]> = [
  ['/api/v1/auth/me', { id: 'e2e-user', email: 'e2e@forma.test' }],
  /*
   * El embudo público (FOR-190). Las cifras son las del mockup: hombre de 45
   * años, 75 kg, 182 cm, moderado, con un objetivo que ajusta un -20 %.
   */
  [
    '/api/v1/public/plan-generator/energy-requirement',
    {
      basalKcal: 1668,
      activityFactor: 1.55,
      dailyKcal: 2585,
      objectiveFactor: 0.8,
      planKcal: 2068,
    },
  ],
  ['/api/v1/public/plan-generator', { email: 'e2e@forma.test', planKcal: 2068, mealsPerDay: 5 }],
  [
    '/api/v1/profile',
    {
      name: 'Diego',
      email: 'e2e@forma.test',
      unitPreferences: {
        weightUnit: 'KG',
        heightUnit: 'CM',
        distanceUnit: 'KM',
        energyUnit: 'KCAL',
      },
      themeMode: 'DARK',
      // feat/onboarding-primera-vez: AppShell mounts OnboardingGate, which reads
      // this flag and redirects to /onboarding when it is false. Fixed true here
      // so the fixture-backed app keeps landing on /app — the layout specs are
      // about the app screens, not the first-run flow.
      firstRunCompleted: true,
    },
  ],
  ['/api/v1/body/measurements', MEASUREMENTS],
  /*
   * ADR-015 slice 3: the onboarding wizard's final submission. `firstRunCompleted:
   * true` above means the fixture-backed app never actually reaches /onboarding on
   * its own, but a fixture-backed dev session that clears that flag by hand (or a
   * future layout check that does) must not hit the "no fixture" 404 path — see the
   * note on `fixtureFor` below. `/current` answers the same shape a freshly-created
   * PENDING request would have, matched independently of the POST above by its own,
   * longer pathname.
   */
  [
    '/api/v1/plan-requests',
    {
      id: '00000000-0000-4000-8000-000000000001',
      status: 'PENDING',
      mainGoal: 'COMPOSICION',
      planObjective: 'WEIGHT_LOSS',
      planKcal: 2078,
      trainingDaysPerWeek: 0,
      trainingWeekdays: [],
      equipment: [],
      mealsPerDay: 5,
      dietPattern: 'UNSPECIFIED',
      cuisineStyle: 'UNSPECIFIED',
      requestedAt: daysAgo(0),
    },
  ],
  [
    '/api/v1/plan-requests/current',
    {
      id: '00000000-0000-4000-8000-000000000001',
      status: 'PENDING',
      mainGoal: 'COMPOSICION',
      planObjective: 'WEIGHT_LOSS',
      planKcal: 2078,
      trainingDaysPerWeek: 0,
      trainingWeekdays: [],
      equipment: [],
      mealsPerDay: 5,
      dietPattern: 'UNSPECIFIED',
      cuisineStyle: 'UNSPECIFIED',
      requestedAt: daysAgo(0),
    },
  ],
  [
    '/api/v1/plan-requests/latest',
    {
      id: '00000000-0000-4000-8000-000000000001',
      status: 'PENDING',
      nutritionPlanId: null,
      hasDrift: false,
    },
  ],
  [
    '/api/v1/plan-requests/00000000-0000-4000-8000-000000000001/retry',
    {
      id: '00000000-0000-4000-8000-000000000002',
      status: 'PENDING',
      nutritionPlanId: null,
      hasDrift: false,
    },
  ],
  [
    '/api/v1/insights/weekly',
    {
      checkIn: {
        weekStartDate: '2026-07-20',
        latestWeightKg: 74.0,
        latestBodyFatPercentage: 15.0,
        latestLeanMassKg: 62.9,
        plannedRunningSessions: 3,
        completedRunningSessions: 2,
        plannedStrengthSessions: 2,
        completedStrengthSessions: 2,
      },
      main: {
        category: 'BODY',
        severity: 'ACTION',
        message:
          'La grasa corporal sube varias semanas seguidas; recorta unas 100 kcal al día como ajuste mínimo.',
        reason:
          'La grasa corporal sube de forma sostenida durante 2 semanas seguidas (semana 10: 14.7% → semana 11: 15.3% → semana 12: 15.9%).',
        createdAt: '2026-07-26T08:00:00Z',
      },
      secondary: [],
      generatedAt: '2026-07-26T08:00:00Z',
    },
  ],
  ['/api/v1/insights/history', []],
  /*
   * `currentStreakDays` / `longestStreakDays` / `asOf`, which is what the
   * FOR-139 endpoint returns and what `Streak` (src/api/progress.ts) declares.
   * This used to read `{ currentWeeks, bestWeeks }` — a *successful* response of
   * the wrong shape, which is exactly the failure the note at the top of this
   * file warns about: the racha tile rendered its ready state with the numbers
   * missing ("días", "Récord: días") and nothing failed loudly enough to notice.
   */
  [
    '/api/v1/progress/streak',
    { currentStreakDays: 4, longestStreakDays: 12, asOf: daysAgo(0).slice(0, 10) },
  ],
  ['/api/v1/progress/weekly-history', { weeks: [] }],
  ['/api/v1/progress/photos', { photos: [] }],
  // `{ goals: [...] }`, not a bare array — and a goal rather than none, so the
  // goals page renders its list layout (its empty state hides half the page).
  [
    '/api/v1/goals',
    {
      goals: [
        {
          id: 'g1',
          title: 'Bajar a 12% de grasa corporal',
          metric: 'BODY_FAT_PCT',
          target: 12,
          dueDate: '2026-12-31',
          status: 'ACTIVE',
          progress: { current: 15.0, target: 12, ratio: 0.42, source: 'BODY_MEASUREMENT' },
          milestones: [{ id: 'm1', label: '15%', target: 15, completed: true }],
        },
      ],
    },
  ],
  // Los grupos de alimento con su glifo: la tarjeta de cada comida los dibuja (V43).
  [
    '/api/v1/categories',
    [
      { scope: 'FOOD', code: 'CARBOHIDRATO', label: 'Carbohidrato', icon: '🌾' },
      { scope: 'FOOD', code: 'PROTEINA', label: 'Proteína', icon: '🍗' },
      { scope: 'FOOD', code: 'FRUTA', label: 'Fruta', icon: '🍎' },
      { scope: 'FOOD', code: 'VERDURA', label: 'Verdura', icon: '🥦' },
      { scope: 'FOOD', code: 'GRASA', label: 'Grasa', icon: '🫒' },
      { scope: 'FOOD', code: 'LACTEO', label: 'Lácteo', icon: '🥛' },
    ],
  ],
  ['/api/v1/nutrition/days/running', NUTRITION_DAY],
  ['/api/v1/nutrition/day', NUTRITION_DAY],
  [
    '/api/v1/nutrition/week',
    {
      weekStartDate: '2026-08-03',
      weekNumber: 1,
      days: [
        { weekNumber: 1, dayNumber: 1, date: '2026-08-03', day: NUTRITION_DAY },
        { weekNumber: 1, dayNumber: 2, date: '2026-08-04', day: NUTRITION_DAY },
      ],
    },
  ],
  // Matched on the pathname, so the `?date=` the page sends does not have to be guessed here.
  ['/api/v1/nutrition/consumption', NUTRITION_CONSUMPTION],
  ['/api/v1/nutrition/plans', NUTRITION_PLANS],
  [
    '/api/v1/foods',
    [
      {
        id: 'oats',
        name: 'Copos de avena',
        servingSizeG: 60,
        kcal: 370,
        proteinG: 13,
        carbsG: 60,
        fatG: 7,
        foodGroupId: 'CARBOHIDRATO',
        primaryMacro: 'CARBS',
        preparation: 'CRUDO',
        unitWeightGrams: null,
        shelfLifeDays: null,
        nonPerishable: true,
      },
      {
        id: 'eggs',
        name: 'Huevos',
        servingSizeG: 120,
        kcal: 143,
        proteinG: 13,
        carbsG: 1,
        fatG: 10,
        foodGroupId: 'PROTEINA',
        primaryMacro: 'FAT',
        preparation: 'CRUDO',
        unitWeightGrams: 60,
        shelfLifeDays: 21,
        nonPerishable: false,
      },
      {
        id: 'whey-protein',
        name: 'Whey proteína',
        servingSizeG: 30,
        kcal: 390,
        proteinG: 78,
        carbsG: 8,
        fatG: 6,
        foodGroupId: 'PROTEINA',
        primaryMacro: 'PROTEIN',
        preparation: 'TAL_CUAL',
        unitWeightGrams: null,
        shelfLifeDays: null,
        nonPerishable: true,
      },
      {
        id: 'salad',
        name: 'Ensalada preparada',
        servingSizeG: 150,
        kcal: 25,
        proteinG: 1.5,
        carbsG: 4,
        fatG: 0.2,
        foodGroupId: 'VERDURA',
        primaryMacro: 'CARBS',
        preparation: 'TAL_CUAL',
        unitWeightGrams: null,
        shelfLifeDays: 5,
        nonPerishable: false,
      },
    ],
  ],
  ['/api/v1/foods/oats/servings', []],
  ['/api/v1/foods/eggs/servings', []],
  ['/api/v1/foods/eggs/tags', []],
  ['/api/v1/tags', []],
  // All three provider rows the backend knows about, so the settings checks
  // see what the UI does with the two FORMA does not offer yet.
  [
    '/api/v1/integrations',
    {
      providers: [
        {
          provider: 'WITHINGS',
          status: 'DISCONNECTED',
          connectedAt: null,
          lastSyncAt: null,
          lastSyncOutcome: null,
        },
        {
          provider: 'GOOGLE_FIT',
          status: 'DISCONNECTED',
          connectedAt: null,
          lastSyncAt: null,
          lastSyncOutcome: null,
        },
        {
          provider: 'APPLE_HEALTH',
          status: 'DISCONNECTED',
          connectedAt: null,
          lastSyncAt: null,
          lastSyncOutcome: null,
        },
      ],
    },
  ],
  ['/api/v1/training/week', TRAINING_WEEK],
  ['/api/v1/stores', STORES],
  ['/api/v1/store-products', STORE_PRODUCTS],
  ['/api/v1/shopping/pantry', PANTRY_ITEMS],
  ['/api/v1/shopping/pantry/expiring-soon', PANTRY_EXPIRING_SOON],
  [
    '/api/v1/shopping/list',
    {
      weekStartDate: '2026-07-20',
      status: 'ACTIVE',
      generatedAt: '2026-07-20T06:00:00Z',
      source: 'PLAN',
      sourcePlanId: '00000000-0000-4000-8000-0000000000a1',
      sourcePlanName: 'Recomposición 12 semanas',
      stale: false,
      items: [
        {
          id: 's1',
          productId: 'p1',
          productName: 'Atún claro al natural Hacendado',
          category: 'PROTEINAS',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 2,
          packageSize: '3 × 80 g',
          estimatedCostEur: 1.35,
          checked: false,
          requiredGrams: 160,
          quantityCalculated: true,
          foodId: 'tuna',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(2, false),
          uses: [
            {
              dayOfWeek: 'TUESDAY',
              mealType: 'DINNER',
              mealName: 'Cena',
              dishName: null,
              grams: 80,
            },
            {
              dayOfWeek: 'THURSDAY',
              mealType: 'DINNER',
              mealName: 'Cena',
              dishName: 'Ensalada templada de atún',
              grams: 80,
            },
          ],
        },
        {
          id: 's2',
          productId: 'p2',
          productName: 'Almendra natural Hacendado',
          category: 'GRASAS_Y_ACEITES',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 4,
          packageSize: '200 g',
          estimatedCostEur: 2.65,
          checked: false,
          requiredGrams: 120,
          quantityCalculated: true,
          foodId: 'almonds-walnuts',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(12, true),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'SNACK',
              mealName: 'Merienda',
              dishName: null,
              grams: 30,
            },
            {
              dayOfWeek: 'WEDNESDAY',
              mealType: 'SNACK',
              mealName: 'Merienda',
              dishName: null,
              grams: 30,
            },
            {
              dayOfWeek: 'FRIDAY',
              mealType: 'SNACK',
              mealName: 'Merienda',
              dishName: null,
              grams: 30,
            },
            {
              dayOfWeek: 'SUNDAY',
              mealType: 'SNACK',
              mealName: 'Merienda',
              dishName: null,
              grams: 30,
            },
          ],
        },
        {
          id: 's3',
          productId: 'p3',
          productName: 'Claras de huevo líquidas pasteurizadas',
          category: 'PROTEINAS',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 3,
          packageSize: '1 L',
          estimatedCostEur: 2.1,
          checked: false,
          requiredGrams: 600,
          quantityCalculated: true,
          foodId: 'egg-whites',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(2, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 200,
            },
            {
              dayOfWeek: 'WEDNESDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 200,
            },
            {
              dayOfWeek: 'FRIDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 200,
            },
          ],
        },
        {
          id: 's4',
          productId: 'p4',
          productName: 'Ensalada mezcla 4 estaciones lavada',
          category: 'FRUTAS_Y_VERDURAS',
          quantity: 2,
          catalogued: true,
          unit: 'UD',
          servings: 3,
          packageSize: '250 g',
          estimatedCostEur: 1.8,
          checked: false,
          requiredGrams: 450,
          quantityCalculated: true,
          foodId: 'salad',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(2, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'DINNER',
              mealName: 'Cena',
              dishName: 'Merluza con patata y ensalada',
              grams: 150,
            },
            {
              dayOfWeek: 'WEDNESDAY',
              mealType: 'DINNER',
              mealName: 'Cena',
              dishName: null,
              grams: 150,
            },
            {
              dayOfWeek: 'SATURDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: null,
              grams: 150,
            },
          ],
        },
        {
          id: 's5',
          productId: 'p5',
          productName: 'Copos de avena Brüggen',
          category: 'CEREALES_Y_LEGUMBRES',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 3,
          packageSize: '800 g',
          estimatedCostEur: 1.45,
          checked: false,
          requiredGrams: 900,
          quantityCalculated: true,
          foodId: 'oats',
          pantryDeductedGrams: 600,
          coveredByPantry: false,
          ...priceMeta(2, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Bol de avena y proteína',
              grams: 300,
            },
            {
              dayOfWeek: 'THURSDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Bol de avena y proteína',
              grams: 300,
            },
            {
              dayOfWeek: 'SATURDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: null,
              grams: 300,
            },
          ],
        },
        {
          id: 's6',
          productId: 'p6',
          productName: 'Salmón fresco',
          category: 'PROTEINAS',
          quantity: 2,
          catalogued: true,
          unit: 'UD',
          servings: 3,
          packageSize: '500 g',
          estimatedCostEur: 9.98,
          checked: false,
          requiredGrams: 680,
          quantityCalculated: true,
          foodId: 'salmon',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(14, true, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: null,
              grams: 280,
            },
            {
              dayOfWeek: 'WEDNESDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: 'Salmón al horno con patata',
              grams: 200,
            },
            {
              dayOfWeek: 'THURSDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: 'Pasta integral con salmón',
              grams: 200,
            },
          ],
        },
        {
          id: 's7',
          productId: 'p7',
          productName: 'Huevos camperos',
          category: 'LACTEOS_Y_HUEVOS',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 3,
          packageSize: '12 uds',
          estimatedCostEur: 2.75,
          checked: false,
          requiredGrams: 180,
          quantityCalculated: true,
          foodId: 'eggs',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(2, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 60,
            },
            {
              dayOfWeek: 'WEDNESDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 60,
            },
            {
              dayOfWeek: 'FRIDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Tortilla de claras y pan integral',
              grams: 60,
            },
          ],
        },
        {
          id: 's8',
          productId: 'p8',
          productName: 'Boniato a granel',
          category: 'CEREALES_Y_LEGUMBRES',
          quantity: 1,
          catalogued: true,
          unit: 'UD',
          servings: 2,
          packageSize: 'kg',
          estimatedCostEur: 2.35,
          checked: false,
          requiredGrams: 500,
          quantityCalculated: false,
          foodId: 'sweet-potato',
          pantryDeductedGrams: 0,
          coveredByPantry: false,
          ...priceMeta(null, false),
          uses: [
            {
              dayOfWeek: 'TUESDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: null,
              grams: 250,
            },
            {
              dayOfWeek: 'FRIDAY',
              mealType: 'LUNCH',
              mealName: 'Comida',
              dishName: null,
              grams: 250,
            },
          ],
        },
        {
          id: 's9',
          productId: 'p9',
          productName: 'Whey proteína 1 kg',
          category: 'PROTEINAS',
          quantity: 0,
          catalogued: true,
          unit: 'UD',
          servings: 2,
          packageSize: '1 kg',
          estimatedCostEur: 0,
          checked: false,
          requiredGrams: 190,
          quantityCalculated: true,
          foodId: 'whey-protein',
          pantryDeductedGrams: 190,
          coveredByPantry: true,
          ...priceMeta(null, false),
          uses: [
            {
              dayOfWeek: 'MONDAY',
              mealType: 'BREAKFAST',
              mealName: 'Desayuno',
              dishName: 'Bol de avena y proteína',
              grams: 95,
            },
            {
              dayOfWeek: 'THURSDAY',
              mealType: 'SNACK',
              mealName: 'Merienda',
              dishName: null,
              grams: 95,
            },
          ],
        },
        // Artículos manuales (#324): texto libre sin precio («Fruta ×7», cubre el aviso de fruta)
        // y producto de tienda con precio (suma a la compra semanal sin tocar «coste de lo que comes»).
        manualShoppingItem('s10', 'Fruta', 7),
        manualShoppingItem('s11', 'Aceite de oliva virgen extra Hacendado', 1, {
          productId: 'p11',
          category: 'GRASAS_Y_ACEITES',
          catalogued: true,
          packageSize: 'Botella 1 L',
          unitPriceEur: 4.8,
          estimatedCostEur: 4.8,
          foodId: 'olive-oil',
          ...priceMeta(2, false, true, 'MANUAL'),
        }),
      ],
      // Compra de esta semana: 24.43 € (plan) + 4.80 € (manual con precio) = 29.23 €;
      // coste de lo que comes: 21.85 € (los manuales no alteran el coste del plan).
      budget: {
        weeklyEur: 29.23,
        monthlyEur: 126.57,
        weeklyThresholdEur: 120,
        overThreshold: false,
        weeklyConsumptionEur: 21.85,
        consumptionOmittedItems: 1,
      },
      // Comidas del plan no cubiertas por la lista (#305, #324): las 7 piezas de fruta aparecen
      // marcadas como «añadido a mano» por «Fruta ×7»; domingo sigue con el atajo «Añadir a la lista».
      uncovered: [
        ...FRUIT_MEALS.map(([dayOfWeek, mealType, mealName]) => ({
          dayOfWeek,
          mealType,
          mealName,
          reason: 'INSTRUCTIONS_WITH_ITEMS',
          text: FRUIT_TEXT,
          coveredManually: true,
        })),
        {
          dayOfWeek: 'SUNDAY',
          mealType: 'LUNCH',
          mealName: 'Comida',
          reason: 'INSTRUCTIONS_ONLY',
          text: 'Comida libre controlada: una proteína, un carbohidrato y una verdura.',
          coveredManually: false,
        },
        {
          dayOfWeek: 'SUNDAY',
          mealType: 'DINNER',
          mealName: 'Cena',
          reason: 'INSTRUCTIONS_WITH_ITEMS',
          text: 'Pescado o huevos, a elegir. El Excel ofrece las dos y no elige.',
          coveredManually: false,
        },
      ],
    },
  ],
];

/** What an endpoint answers: the exact-path table, plus the one rule that cannot be a fixed path. */
export interface FixtureResponse {
  readonly status: number;
  readonly body: unknown;
}

/*
 * The strength prescriptions, mirroring `WorkoutTemplateCatalog.java` and the
 * display names in `V24__exercise_catalog.sql`. The session detail dialog and
 * the "Entrenar" page both read this endpoint, so without it `dev:fixtures`
 * renders their breakdowns as error states.
 */
const WORKOUTS: Record<string, unknown> = {
  PUSH: {
    workoutType: 'PUSH',
    items: [
      {
        exerciseId: 'dumbbell-bench-press',
        exerciseName: 'Press de banca con mancuernas',
        order: 1,
        sets: 4,
        repScheme: 'RANGE',
        repsMin: 8,
        repsMax: 12,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'dumbbell-shoulder-press',
        exerciseName: 'Press de hombro con mancuernas',
        order: 2,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 8,
        repsMax: 10,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'push-up',
        exerciseName: 'Flexiones',
        order: 3,
        sets: 3,
        repScheme: 'AMRAP',
        restSeconds: 60,
        rir: 1,
      },
      {
        exerciseId: 'lateral-raise',
        exerciseName: 'Elevaciones laterales',
        order: 4,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 12,
        repsMax: 20,
        restSeconds: 45,
        rir: 2,
      },
      {
        exerciseId: 'plank',
        exerciseName: 'Plancha',
        order: 5,
        sets: 3,
        repScheme: 'TIME_HOLD',
        durationSecondsMin: 45,
        durationSecondsMax: 75,
        restSeconds: 45,
        rir: 2,
      },
    ],
  },
  PULL: {
    workoutType: 'PULL',
    items: [
      {
        exerciseId: 'pull-up',
        exerciseName: 'Dominadas',
        order: 1,
        sets: 4,
        repScheme: 'AMRAP',
        restSeconds: 120,
        rir: 1,
      },
      {
        exerciseId: 'dumbbell-row',
        exerciseName: 'Remo con mancuerna',
        order: 2,
        sets: 4,
        repScheme: 'RANGE',
        repsMin: 8,
        repsMax: 12,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'band-face-pull',
        exerciseName: 'Face pull con banda',
        order: 3,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 15,
        repsMax: 25,
        restSeconds: 45,
        rir: 2,
      },
      {
        exerciseId: 'biceps-curl',
        exerciseName: 'Curl de bíceps',
        order: 4,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 10,
        repsMax: 15,
        restSeconds: 60,
        rir: 2,
      },
      {
        exerciseId: 'rear-delt-fly',
        exerciseName: 'Pájaros posteriores',
        order: 5,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 12,
        repsMax: 20,
        restSeconds: 45,
        rir: 2,
      },
    ],
  },
  LEGS: {
    workoutType: 'LEGS',
    items: [
      {
        exerciseId: 'goblet-squat',
        exerciseName: 'Sentadilla goblet',
        order: 1,
        sets: 4,
        repScheme: 'RANGE',
        repsMin: 10,
        repsMax: 15,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'dumbbell-rdl',
        exerciseName: 'Peso muerto rumano con mancuernas',
        order: 2,
        sets: 4,
        repScheme: 'RANGE',
        repsMin: 8,
        repsMax: 12,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'reverse-lunge',
        exerciseName: 'Zancada hacia atrás',
        order: 3,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 10,
        repsMax: 12,
        restSeconds: 90,
        rir: 2,
      },
      {
        exerciseId: 'calf-raise',
        exerciseName: 'Elevación de gemelos',
        order: 4,
        sets: 4,
        repScheme: 'RANGE',
        repsMin: 15,
        repsMax: 25,
        restSeconds: 45,
        rir: 1,
      },
      {
        exerciseId: 'dead-bug',
        exerciseName: 'Dead bug',
        order: 5,
        sets: 3,
        repScheme: 'RANGE',
        repsMin: 10,
        repsMax: 15,
        restSeconds: 45,
        rir: 2,
      },
    ],
  },
};

/**
 * Which workout template backs each strength session's set grid — mirrors
 * `TRAINING_WEEK` above, so the grid the set-log fixture answers with is the
 * same one `getWorkout` already serves for that session.
 */
const SESSION_WORKOUT_TYPES: Record<string, string> = {
  'TUESDAY:STRENGTH': 'PUSH',
  'THURSDAY:STRENGTH': 'PULL',
  'SUNDAY:STRENGTH': 'LEGS',
};

/**
 * The full per-set grid for a session's current workout template, all
 * unlogged (training-set-log, design D6): every fixture-backed run starts a
 * fresh week, and a fresh week's log is empty (spec "la semana nueva arranca
 * limpia"). Not the template itself served twice — this mirrors what the real
 * `GET .../sets` endpoint answers, one `LoggedSetResponse` per `(exerciseId,
 * setNumber)` the template prescribes.
 */
function emptySetGrid(
  sessionId: string,
): { exerciseId: string; setNumber: number; weightKg: null; reps: null; done: false }[] {
  const workout = WORKOUTS[SESSION_WORKOUT_TYPES[sessionId] ?? ''] as
    { items: { exerciseId: string; sets: number }[] } | undefined;
  if (!workout) return [];
  return workout.items.flatMap((item) =>
    Array.from({ length: item.sets }, (_, index) => ({
      exerciseId: item.exerciseId,
      setNumber: index + 1,
      weightKg: null,
      reps: null,
      done: false,
    })),
  );
}

/**
 * Resolves a request path to its fixture.
 *
 * <p>An unstubbed endpoint answers 404 rather than `{}`: a widget handles a
 * failed request by rendering its error state, but an empty object is a
 * *successful* response of the wrong shape, and reading a field off it throws
 * and takes the whole page down.
 */
export function fixtureFor(pathname: string, method = 'GET'): FixtureResponse {
  if (pathname === '/api/v1/nutrition/log' && method === 'POST') {
    return { status: 201, body: { ...JOURNAL_ENTRY, date: NUTRITION_CONSUMPTION.date } };
  }
  if (pathname === `/api/v1/nutrition/log/${JOURNAL_ENTRY.id}`) {
    return method === 'DELETE'
      ? { status: 204, body: undefined }
      : { status: 200, body: { ...JOURNAL_ENTRY, date: NUTRITION_CONSUMPTION.date } };
  }

  /*
   * The muscle map is per session, so it cannot be a fixed path: the id sits in
   * the middle of the URL and arrives percent-encoded (`SUNDAY%3ASTRENGTH`). A
   * session with no entry answers an empty list, which is exactly what the real
   * endpoint does for a run.
   */
  /* Same shape of problem as the muscle map: the workout type sits in the URL. */
  const workout = /\/training\/workouts\/([^/]+)$/.exec(pathname);
  if (workout) {
    const type = decodeURIComponent(workout[1]).toUpperCase();
    const found = WORKOUTS[type];
    return found
      ? { status: 200, body: found }
      : { status: 404, body: { message: `No workout template for ${type}` } };
  }

  const muscleMap = /\/training\/sessions\/([^/]+)\/muscle-map$/.exec(pathname);
  if (muscleMap) {
    const sessionId = decodeURIComponent(muscleMap[1]);
    return { status: 200, body: { sessionId, muscles: MUSCLE_MAPS[sessionId] ?? [] } };
  }

  /*
   * Set-write path first — it is a prefix-superset of the read path below
   * (`…/sets/{exerciseId}/{setNumber}` vs `…/sets`), so it must match first or
   * the read regex's `$` anchor would simply fail to match and fall through
   * anyway; checking the more specific path first keeps the intent obvious.
   * `fixtureFor` never sees the request method or body (see `stubApi`/
   * `devApiFixtures`), so this always answers with the written identifiers and
   * a plausible stored value rather than echoing what the caller actually sent.
   */
  const putSet = /\/training\/sessions\/([^/]+)\/sets\/([^/]+)\/(\d+)$/.exec(pathname);
  if (putSet) {
    const [, , exerciseIdRaw, setNumberRaw] = putSet;
    return {
      status: 200,
      body: {
        exerciseId: decodeURIComponent(exerciseIdRaw),
        setNumber: Number(setNumberRaw),
        weightKg: null,
        reps: null,
        done: false,
      },
    };
  }

  const sessionSets = /\/training\/sessions\/([^/]+)\/sets$/.exec(pathname);
  if (sessionSets) {
    const sessionId = decodeURIComponent(sessionSets[1]);
    return { status: 200, body: { sessionId, sets: emptySetGrid(sessionId) } };
  }

  // A2 (D5): restarting the plan cycle returns 204 No Content.
  if (pathname === '/api/v1/training/plan/restart') {
    return { status: 204, body: {} };
  }

  if (pathname === '/api/v1/shopping/list/items' && method === 'POST') {
    const listMatch = FIXTURES.find(([fixturePath]) => fixturePath === '/api/v1/shopping/list');
    return { status: 201, body: listMatch ? listMatch[1] : {} };
  }

  if (/^\/api\/v1\/shopping\/list\/items\/[^/]+$/.test(pathname) && method === 'DELETE') {
    return { status: 204, body: undefined };
  }

  const pantryItemMatch = /^\/api\/v1\/shopping\/pantry\/([^/]+)$/.exec(pathname);
  if (pantryItemMatch) {
    if (method === 'DELETE') {
      return { status: 204, body: undefined };
    }
    if (method === 'PUT') {
      const foodId = decodeURIComponent(pantryItemMatch[1]);
      const existing = PANTRY_ITEMS.find((entry) => entry.foodId === foodId);
      return {
        status: 200,
        body: existing ?? {
          id: `pan-${foodId}`,
          foodId,
          foodName: foodId,
          grams: 500,
          addedOn: isoDateOffset(0),
          expiresOn: null,
          expired: false,
          expiringSoon: false,
          daysUntilExpiry: null,
          source: 'MANUAL',
          consumptionSource: null,
          shelfLifeDays: null,
          nonPerishable: false,
        },
      };
    }
  }

  if (pathname === '/api/v1/profile/objectives' && method === 'PATCH') {
    const profileMatch = FIXTURES.find(([fixturePath]) => fixturePath === '/api/v1/profile');
    return { status: 200, body: profileMatch ? profileMatch[1] : {} };
  }

  if (pathname === '/api/v1/store-products/refresh') {
    if (method === 'POST') {
      return {
        status: 202,
        body: {
          status: 'COMPLETED',
          candidates: 3,
          processed: 3,
          refreshed: 2,
          unavailable: 1,
          failed: 0,
          startedAt: daysAgo(0),
          finishedAt: daysAgo(0),
        },
      };
    }
    return { status: 200, body: STORE_REFRESH_IDLE };
  }

  if (
    /^\/api\/v1\/nutrition\/plans\/[^/]+\/days\/\d+\/\d+\/scale$/.test(pathname) &&
    method === 'POST'
  ) {
    return { status: 200, body: NUTRITION_PLANS[0] };
  }

  const match = FIXTURES.find(([fixturePath]) => pathname === fixturePath);
  return match
    ? { status: 200, body: match[1] }
    : { status: 404, body: { message: `No fixture for ${pathname}` } };
}
