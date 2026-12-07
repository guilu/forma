import { useEffect, useState, type FormEvent } from 'react';
import { Button } from '../../components/Button';
import { SelectField, TextField } from '../../components/FormField';
import { Icon } from '../../components/Icon';
import { useNotify } from '../../components/NotificationProvider';
import { ApiRequestError } from '../../api/client';
import { listEquivalences, type FoodEquivalence } from '../../api/equivalences';
import { listFoods, type CatalogFood } from '../../api/foods';
import { listRecipes, type Recipe } from '../../api/recipes';
import { listServings, type FoodServing } from '../../api/servings';
import {
  createPlan,
  scalePlanDay,
  updatePlan,
  type DayType,
  type MealTypeCode,
  type NewPlan,
  type NutritionPlan,
  type PlanMacros,
  type PlanTotals,
} from '../../api/plans';
import styles from './PlanEditor.module.css';

/**
 * Create/edit form for a nutrition plan (V53/V54).
 *
 * <p>No macro fields anywhere, and that is the point: a day's totals are the sum
 * over its meals of what the catalog holds, so there is nothing here to type
 * them into. What each day comes to is shown beside its name, read back from
 * the server rather than computed here — a second copy of that arithmetic is
 * exactly what the model refused to store.
 *
 * <p>The one number a day DOES take is its target, which is a decision and
 * cannot be computed. Left empty it means nobody decided, and the day falls back
 * to the plan's and then to the profile's — so an empty field here is a real
 * answer, not a missing one.
 *
 * <p>An amount is grams unless a portion is chosen beside it, in which case it
 * counts portions: `1` and "Mediano" is one medium banana, and its grams follow
 * from what that portion weighs. A food's portions are fetched the first time it
 * is picked and kept, so choosing oats in nine meals asks once.
 */
interface PlanEditorProps {
  /** Absent when creating. */
  readonly plan?: NutritionPlan;
  readonly onCancel: () => void;
  readonly onSaved: () => void;
}

const WEEKDAYS = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];

const DAY_TYPES: ReadonlyArray<{ readonly value: DayType | ''; readonly label: string }> = [
  { value: '', label: 'Sin clasificar' },
  { value: 'RUNNING', label: 'Carrera' },
  { value: 'STRENGTH', label: 'Fuerza' },
  { value: 'REST', label: 'Descanso' },
];

const MEAL_TYPES: ReadonlyArray<{ readonly value: MealTypeCode; readonly label: string }> = [
  { value: 'BREAKFAST', label: 'Desayuno' },
  { value: 'MID_MORNING', label: 'Media mañana' },
  { value: 'LUNCH', label: 'Comida' },
  { value: 'SNACK', label: 'Merienda' },
  { value: 'PRE_WORKOUT', label: 'Pre-entreno' },
  { value: 'POST_WORKOUT', label: 'Post-entreno' },
  { value: 'DINNER', label: 'Cena' },
];

interface ItemDraft {
  readonly kind: 'food' | 'recipe';
  readonly foodId: string;
  readonly recipeId: string;
  readonly servingId: string;
  readonly amount: string;
  readonly preparationNotes: string;
  readonly optional: boolean;
  /** What it works out to, as the server last said. Never recomputed here. */
  readonly grams?: number;
  readonly calories?: number;
}

interface MealDraft {
  readonly mealType: MealTypeCode;
  readonly name: string;
  readonly scheduledTime: string;
  readonly optional: boolean;
  readonly instructions: string;
  readonly items: ItemDraft[];
}

interface DayDraft {
  readonly weekNumber: number;
  readonly dayNumber: number;
  readonly dayType: DayType | '';
  readonly targetKcal: string;
  readonly targetProteinG: string;
  readonly targetCarbsG: string;
  readonly targetFatG: string;
  readonly notes: string;
  readonly meals: MealDraft[];
  readonly totals?: PlanTotals;
  readonly effectiveTargets?: PlanMacros;
}

const EMPTY_ITEM: ItemDraft = {
  kind: 'food',
  foodId: '',
  recipeId: '',
  servingId: '',
  amount: '',
  preparationNotes: '',
  optional: false,
};

export function PlanEditor({ plan, onCancel, onSaved }: PlanEditorProps) {
  const notify = useNotify();
  const creating = plan === undefined;
  const [name, setName] = useState(plan?.name ?? '');
  const [description, setDescription] = useState(plan?.description ?? '');
  const [objective] = useState(plan?.objective ?? '');
  const [startDate, setStartDate] = useState(plan?.startDate ?? '');
  const [endDate, setEndDate] = useState(plan?.endDate ?? '');
  const [kcalMin, setKcalMin] = useState(numberField(plan?.targets.kcalMin));
  const [kcalMax, setKcalMax] = useState(numberField(plan?.targets.kcalMax));
  const [proteinG, setProteinG] = useState(numberField(plan?.targets.proteinG));
  const [carbsG, setCarbsG] = useState(numberField(plan?.targets.carbsG));
  const [fatG, setFatG] = useState(numberField(plan?.targets.fatG));
  const [days, setDays] = useState<DayDraft[]>(() => draftDays(plan));
  const [activeWeek, setActiveWeek] = useState<number>(1);
  const [openDay, setOpenDay] = useState<number | undefined>(undefined);
  const [foods, setFoods] = useState<CatalogFood[]>([]);
  const [recipes, setRecipes] = useState<Recipe[]>([]);
  const [servings, setServings] = useState<Record<string, FoodServing[]>>({});
  const [equivalences, setEquivalences] = useState<Record<string, FoodEquivalence[]>>({});
  const [pending, setPending] = useState(false);
  const [scalingDay, setScalingDay] = useState<number | undefined>(undefined);
  const [error, setError] = useState<string | undefined>(undefined);

  useEffect(() => {
    let active = true;
    listFoods()
      .then((rows) => {
        if (active) setFoods(rows);
      })
      .catch(() => undefined);
    listRecipes()
      .then((rows) => {
        if (active) setRecipes(rows);
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  /** Fetches a food's portions once, the first time anybody picks it. */
  const loadServings = (foodId: string) => {
    if (foodId === '' || servings[foodId] !== undefined) return;
    listServings(foodId)
      .then((rows) => setServings((current) => ({ ...current, [foodId]: rows })))
      .catch(() => setServings((current) => ({ ...current, [foodId]: [] })));
  };

  const loadEquivalences = (foodId: string) => {
    if (foodId === '' || equivalences[foodId] !== undefined) return;
    listEquivalences(foodId)
      .then((rows) => setEquivalences((current) => ({ ...current, [foodId]: rows })))
      .catch(() => setEquivalences((current) => ({ ...current, [foodId]: [] })));
  };

  useEffect(() => {
    days.forEach((day) =>
      day.meals.forEach((meal) =>
        meal.items.forEach((item) => {
          loadServings(item.foodId);
          loadEquivalences(item.foodId);
        }),
      ),
    );
    // Only on mount: later picks load through the change handler, and re-running this on every
    // keystroke would ask for the same portions again on every character typed into an amount.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const patchDay = (at: number, patch: Partial<DayDraft>) =>
    setDays((current) => current.map((day, i) => (i === at ? { ...day, ...patch } : day)));

  const patchMeal = (dayAt: number, mealAt: number, patch: Partial<MealDraft>) =>
    setDays((current) =>
      current.map((day, i) =>
        i === dayAt
          ? {
              ...day,
              meals: day.meals.map((meal, j) => (j === mealAt ? { ...meal, ...patch } : meal)),
            }
          : day,
      ),
    );

  const patchItem = (dayAt: number, mealAt: number, itemAt: number, patch: Partial<ItemDraft>) =>
    setDays((current) =>
      current.map((day, i) =>
        i === dayAt
          ? {
              ...day,
              meals: day.meals.map((meal, j) =>
                j === mealAt
                  ? {
                      ...meal,
                      items: meal.items.map((item, k) =>
                        k === itemAt ? { ...item, ...patch } : item,
                      ),
                    }
                  : meal,
              ),
            }
          : day,
      ),
    );

  const weeks = [...new Set(days.map((day) => day.weekNumber))].sort((a, b) => a - b);

  const addWeek = () => {
    const nextWeek = (weeks[weeks.length - 1] ?? 1) + 1;
    setDays((current) => [
      ...current,
      ...Array.from({ length: 7 }, (_, index) => emptyDayDraft(nextWeek, index + 1)),
    ]);
    setActiveWeek(nextWeek);
    setOpenDay(undefined);
  };

  async function handleScaleDay(day: DayDraft) {
    if (!plan || scalingDay !== undefined) return;
    setScalingDay(day.dayNumber);
    setError(undefined);
    try {
      const updated = await scalePlanDay(
        plan.id,
        day.weekNumber,
        day.dayNumber,
        numberOrNull(day.targetKcal) ?? undefined,
      );
      setDays(draftDays(updated));
      notify.success('Día ajustado al objetivo calórico.');
    } catch (caught) {
      setError(
        caught instanceof ApiRequestError
          ? caught.message
          : 'No se pudo ajustar el día al objetivo calórico.',
      );
    } finally {
      setScalingDay(undefined);
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (pending) return;
    setPending(true);
    setError(undefined);
    try {
      const payload = toPayload({
        name,
        description,
        objective,
        startDate,
        endDate,
        kcalMin,
        kcalMax,
        proteinG,
        carbsG,
        fatG,
        days,
      });
      if (creating) {
        await createPlan(payload);
        notify.success('Plan creado.');
      } else {
        await updatePlan(plan.id, payload);
        notify.success('Plan actualizado.');
      }
      onSaved();
    } catch (caught) {
      setError(
        caught instanceof ApiRequestError
          ? caught.message
          : 'No se pudo guardar el plan. Inténtalo de nuevo.',
      );
    } finally {
      setPending(false);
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
        id="plan-name"
        label="Nombre"
        value={name}
        required
        disabled={pending}
        onChange={(event) => setName(event.target.value)}
      />
      <TextField
        id="plan-description"
        label="Descripción"
        value={description}
        disabled={pending}
        onChange={(event) => setDescription(event.target.value)}
      />
      <div className={styles.head}>
        <TextField
          id="plan-start"
          label="Empieza el"
          type="date"
          value={startDate}
          disabled={pending}
          onChange={(event) => setStartDate(event.target.value)}
        />
        <TextField
          id="plan-end"
          label="Termina el"
          type="date"
          value={endDate}
          disabled={pending}
          onChange={(event) => setEndDate(event.target.value)}
        />
        <TextField
          id="plan-kcal-min"
          label="kcal mínimas"
          type="number"
          min="0"
          value={kcalMin}
          disabled={pending}
          onChange={(event) => setKcalMin(event.target.value)}
        />
        <TextField
          id="plan-kcal-max"
          label="kcal máximas"
          type="number"
          min="0"
          value={kcalMax}
          disabled={pending}
          onChange={(event) => setKcalMax(event.target.value)}
        />
        <TextField
          id="plan-protein"
          label="Proteína (g)"
          type="number"
          min="0"
          value={proteinG}
          disabled={pending}
          onChange={(event) => setProteinG(event.target.value)}
        />
        <TextField
          id="plan-carbs"
          label="Carbos (g)"
          type="number"
          min="0"
          value={carbsG}
          disabled={pending}
          onChange={(event) => setCarbsG(event.target.value)}
        />
        <TextField
          id="plan-fat"
          label="Grasas (g)"
          type="number"
          min="0"
          value={fatG}
          disabled={pending}
          onChange={(event) => setFatG(event.target.value)}
        />
      </div>
      {/* An empty target is not a target of zero: it means the day falls back to the plan's, and
          the plan's to the profile's. */}
      <p className={styles.hint}>
        Deja un objetivo en blanco y se hereda: el día toma el del plan, y el plan el de tu perfil.
      </p>

      <fieldset className={styles.week}>
        <legend className={styles.legend}>La semana</legend>
        <div className={styles.head}>
          <SelectField
            id="plan-editor-week"
            label="Semana"
            value={activeWeek}
            disabled={pending}
            onChange={(event) => {
              setActiveWeek(Number(event.target.value));
              setOpenDay(undefined);
            }}
          >
            {weeks.map((number) => (
              <option key={number} value={number}>
                Semana {number}
              </option>
            ))}
          </SelectField>
          <Button type="button" variant="ghost" disabled={pending} onClick={addWeek}>
            + Semana
          </Button>
        </div>
        {days.map((day, dayAt) => {
          if (day.weekNumber !== activeWeek) return null;
          const effectiveKcal = day.effectiveTargets?.calories ?? numberOrNull(day.targetKcal);
          const canScale =
            plan !== undefined &&
            effectiveKcal !== null &&
            effectiveKcal > 0 &&
            (day.totals?.calories ?? 0) > 0;
          return (
            <div className={styles.day} key={`${day.weekNumber}-${day.dayNumber}`}>
              <button
                type="button"
                className={styles.dayHead}
                aria-expanded={openDay === day.dayNumber}
                onClick={() => setOpenDay(openDay === day.dayNumber ? undefined : day.dayNumber)}
              >
                <span className={styles.dayName}>{WEEKDAYS[day.dayNumber - 1]}</span>
                <span className={styles.dayMeta}>
                  {day.meals.length} {day.meals.length === 1 ? 'comida' : 'comidas'}
                  {day.totals !== undefined && ` · ${Math.round(day.totals.calories)} kcal`}
                </span>
                <Icon name="chevron" size={16} />
              </button>

              {openDay === day.dayNumber && (
                <div className={styles.dayBody}>
                  <div className={styles.dayFields}>
                    <SelectField
                      id={`day-type-${day.dayNumber}`}
                      label="Tipo de día"
                      value={day.dayType}
                      disabled={pending}
                      onChange={(event) =>
                        patchDay(dayAt, { dayType: event.target.value as DayType | '' })
                      }
                    >
                      {DAY_TYPES.map((option) => (
                        <option key={option.value} value={option.value}>
                          {option.label}
                        </option>
                      ))}
                    </SelectField>
                    <TextField
                      id={`day-kcal-${day.dayNumber}`}
                      label="Objetivo kcal"
                      type="number"
                      min="0"
                      value={day.targetKcal}
                      disabled={pending}
                      onChange={(event) => patchDay(dayAt, { targetKcal: event.target.value })}
                    />
                    <TextField
                      id={`day-protein-${day.dayNumber}`}
                      label="Proteína día (g)"
                      type="number"
                      min="0"
                      value={day.targetProteinG}
                      disabled={pending}
                      onChange={(event) => patchDay(dayAt, { targetProteinG: event.target.value })}
                    />
                    <TextField
                      id={`day-carbs-${day.dayNumber}`}
                      label="Carbos día (g)"
                      type="number"
                      min="0"
                      value={day.targetCarbsG}
                      disabled={pending}
                      onChange={(event) => patchDay(dayAt, { targetCarbsG: event.target.value })}
                    />
                    <TextField
                      id={`day-fat-${day.dayNumber}`}
                      label="Grasas día (g)"
                      type="number"
                      min="0"
                      value={day.targetFatG}
                      disabled={pending}
                      onChange={(event) => patchDay(dayAt, { targetFatG: event.target.value })}
                    />
                  </div>
                  <TextField
                    id={`day-notes-${day.dayNumber}`}
                    label="Notas del día"
                    value={day.notes}
                    disabled={pending}
                    onChange={(event) => patchDay(dayAt, { notes: event.target.value })}
                  />
                  {day.totals && (
                    <p className={styles.hint}>
                      Calculado: {Math.round(day.totals.calories)} kcal · P{' '}
                      {Math.round(day.totals.proteinG)}g · C {Math.round(day.totals.carbsG)}g · G{' '}
                      {Math.round(day.totals.fatG)}g
                      {canScale && (
                        <>
                          {' '}
                          <Button
                            type="button"
                            variant="secondary"
                            loading={scalingDay === day.dayNumber}
                            disabled={pending || scalingDay !== undefined}
                            onClick={() => void handleScaleDay(day)}
                          >
                            Cuadrar kcal ({effectiveKcal})
                          </Button>
                        </>
                      )}
                    </p>
                  )}

                  {day.meals.map((meal, mealAt) => (
                    <div className={styles.meal} key={mealAt}>
                      <div className={styles.mealHead}>
                        <SelectField
                          id={`meal-type-${day.dayNumber}-${mealAt}`}
                          label="Momento"
                          value={meal.mealType}
                          disabled={pending}
                          onChange={(event) =>
                            patchMeal(dayAt, mealAt, {
                              mealType: event.target.value as MealTypeCode,
                            })
                          }
                        >
                          {MEAL_TYPES.map((option) => (
                            <option key={option.value} value={option.value}>
                              {option.label}
                            </option>
                          ))}
                        </SelectField>
                        <TextField
                          id={`meal-name-${day.dayNumber}-${mealAt}`}
                          label="Nombre"
                          value={meal.name}
                          required
                          disabled={pending}
                          onChange={(event) =>
                            patchMeal(dayAt, mealAt, { name: event.target.value })
                          }
                        />
                        <TextField
                          id={`meal-time-${day.dayNumber}-${mealAt}`}
                          label="Hora"
                          type="time"
                          value={meal.scheduledTime}
                          disabled={pending}
                          onChange={(event) =>
                            patchMeal(dayAt, mealAt, { scheduledTime: event.target.value })
                          }
                        />
                        <label className={styles.check}>
                          <input
                            type="checkbox"
                            checked={meal.optional}
                            disabled={pending}
                            onChange={(event) =>
                              patchMeal(dayAt, mealAt, { optional: event.target.checked })
                            }
                          />
                          Opcional
                        </label>
                        <button
                          type="button"
                          aria-label={`Quitar ${meal.name || 'comida'}`}
                          disabled={pending}
                          onClick={() =>
                            patchDay(dayAt, {
                              meals: day.meals.filter((_, j) => j !== mealAt),
                            })
                          }
                        >
                          <Icon name="trash" size={16} />
                        </button>
                      </div>

                      <TextField
                        id={`meal-instructions-${day.dayNumber}-${mealAt}`}
                        label="Regla / instrucciones"
                        value={meal.instructions}
                        disabled={pending}
                        onChange={(event) =>
                          patchMeal(dayAt, mealAt, { instructions: event.target.value })
                        }
                      />

                      {meal.items.map((item, itemAt) => (
                        <div className={styles.line} key={itemAt}>
                          {item.kind === 'recipe' ? (
                            <SelectField
                              id={`item-recipe-${day.dayNumber}-${mealAt}-${itemAt}`}
                              label="Receta"
                              value={item.recipeId}
                              disabled={pending}
                              onChange={(event) =>
                                patchItem(dayAt, mealAt, itemAt, {
                                  recipeId: event.target.value,
                                })
                              }
                            >
                              <option value="">Elige una receta</option>
                              {recipes.map((recipe) => (
                                <option key={recipe.id} value={recipe.id}>
                                  {recipe.name}
                                  {recipe.costPerServingEur != null
                                    ? ` (${recipe.costPerServingEur.toFixed(2)} €/rac.)`
                                    : ''}
                                </option>
                              ))}
                            </SelectField>
                          ) : (
                            <SelectField
                              id={`item-food-${day.dayNumber}-${mealAt}-${itemAt}`}
                              label="Alimento"
                              value={item.foodId}
                              disabled={pending}
                              onChange={(event) => {
                                const foodId = event.target.value;
                                loadServings(foodId);
                                loadEquivalences(foodId);
                                // The portion belonged to the food that was there before; keeping it
                                // would count slices of something that has no slices.
                                patchItem(dayAt, mealAt, itemAt, { foodId, servingId: '' });
                              }}
                            >
                              <option value="">Elige un alimento</option>
                              {foods.map((food) => (
                                <option key={food.id} value={food.id}>
                                  {food.name}
                                </option>
                              ))}
                            </SelectField>
                          )}
                          <TextField
                            id={`item-amount-${day.dayNumber}-${mealAt}-${itemAt}`}
                            label={
                              item.kind === 'recipe' || item.servingId !== ''
                                ? 'Raciones'
                                : 'Gramos'
                            }
                            type="number"
                            min="0.1"
                            step="0.1"
                            value={item.amount}
                            disabled={pending}
                            onChange={(event) =>
                              patchItem(dayAt, mealAt, itemAt, { amount: event.target.value })
                            }
                          />
                          {item.kind === 'food' && (servings[item.foodId] ?? []).length > 0 && (
                            <SelectField
                              id={`item-serving-${day.dayNumber}-${mealAt}-${itemAt}`}
                              label="Ración"
                              value={item.servingId}
                              disabled={pending}
                              onChange={(event) =>
                                patchItem(dayAt, mealAt, itemAt, { servingId: event.target.value })
                              }
                            >
                              <option value="">En gramos</option>
                              {(servings[item.foodId] ?? []).map((serving) => (
                                <option key={serving.id} value={serving.id}>
                                  {serving.name ?? 'Ración'} ({serving.grams} g)
                                </option>
                              ))}
                            </SelectField>
                          )}
                          {item.grams !== undefined &&
                            (item.kind === 'recipe' || item.servingId !== '') && (
                              <span className={styles.resolved}>= {item.grams} g</span>
                            )}
                          {item.kind === 'food' && (equivalences[item.foodId] ?? []).length > 0 && (
                            <SelectField
                              id={`item-swap-${day.dayNumber}-${mealAt}-${itemAt}`}
                              label="Sustituir por"
                              value=""
                              disabled={pending}
                              onChange={(event) => {
                                const eq = (equivalences[item.foodId] ?? []).find(
                                  (candidate) => candidate.id === event.target.value,
                                );
                                if (!eq) return;
                                const sourceGrams =
                                  item.servingId === ''
                                    ? Number(item.amount || 0)
                                    : (item.grams ?? 0);
                                const nextGrams =
                                  sourceGrams > 0
                                    ? Math.round(
                                        (sourceGrams * eq.targetReferenceG) / eq.sourceReferenceG,
                                      )
                                    : Math.round(eq.targetReferenceG);
                                loadServings(eq.targetFoodId);
                                loadEquivalences(eq.targetFoodId);
                                patchItem(dayAt, mealAt, itemAt, {
                                  foodId: eq.targetFoodId,
                                  servingId: '',
                                  amount: String(Math.max(1, nextGrams)),
                                  grams: undefined,
                                });
                              }}
                            >
                              <option value="">Sustituir…</option>
                              {(equivalences[item.foodId] ?? []).map((eq) => (
                                <option key={eq.id} value={eq.id}>
                                  {eq.targetName} ({eq.basis.toLowerCase()})
                                </option>
                              ))}
                            </SelectField>
                          )}
                          <button
                            type="button"
                            aria-label={`Quitar alimento ${itemAt + 1}`}
                            disabled={pending}
                            onClick={() =>
                              patchMeal(dayAt, mealAt, {
                                items: meal.items.filter((_, k) => k !== itemAt),
                              })
                            }
                          >
                            <Icon name="trash" size={16} />
                          </button>
                        </div>
                      ))}

                      <div className={styles.actions}>
                        <Button
                          type="button"
                          variant="ghost"
                          disabled={pending}
                          onClick={() =>
                            patchMeal(dayAt, mealAt, { items: [...meal.items, EMPTY_ITEM] })
                          }
                        >
                          + Alimento
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          disabled={pending}
                          onClick={() =>
                            patchMeal(dayAt, mealAt, {
                              items: [
                                ...meal.items,
                                { ...EMPTY_ITEM, kind: 'recipe', amount: '1' },
                              ],
                            })
                          }
                        >
                          + Receta
                        </Button>
                      </div>
                    </div>
                  ))}

                  <Button
                    type="button"
                    variant="ghost"
                    disabled={pending}
                    onClick={() =>
                      patchDay(dayAt, {
                        meals: [
                          ...day.meals,
                          {
                            mealType: 'BREAKFAST',
                            name: '',
                            scheduledTime: '',
                            optional: false,
                            instructions: '',
                            items: [EMPTY_ITEM],
                          },
                        ],
                      })
                    }
                  >
                    + Comida
                  </Button>
                </div>
              )}
            </div>
          );
        })}
      </fieldset>

      <div className={styles.actions}>
        <Button type="button" variant="ghost" onClick={onCancel} disabled={pending}>
          Cancelar
        </Button>
        <Button type="submit" disabled={pending}>
          Guardar
        </Button>
      </div>
    </form>
  );
}

function emptyDayDraft(weekNumber: number, dayNumber: number): DayDraft {
  return {
    weekNumber,
    dayNumber,
    dayType: '',
    targetKcal: '',
    targetProteinG: '',
    targetCarbsG: '',
    targetFatG: '',
    notes: '',
    meals: [],
  };
}

/** Seven days per week, always. A plan missing Thursday is a plan somebody has not filled in yet. */
function draftDays(plan: NutritionPlan | undefined): DayDraft[] {
  const maxWeek = Math.max(1, ...(plan?.days.map((day) => day.weekNumber) ?? [1]));
  const result: DayDraft[] = [];
  for (let weekNumber = 1; weekNumber <= maxWeek; weekNumber++) {
    for (let dayNumber = 1; dayNumber <= 7; dayNumber++) {
      const stored = plan?.days.find(
        (day) => day.dayNumber === dayNumber && day.weekNumber === weekNumber,
      );
      result.push({
        weekNumber,
        dayNumber,
        dayType: stored?.dayType ?? '',
        targetKcal: numberField(stored?.targets.calories ?? null),
        targetProteinG: numberField(stored?.targets.proteinG ?? null),
        targetCarbsG: numberField(stored?.targets.carbsG ?? null),
        targetFatG: numberField(stored?.targets.fatG ?? null),
        notes: stored?.notes ?? '',
        totals: stored?.totals,
        effectiveTargets: stored?.effectiveTargets,
        meals: (stored?.meals ?? []).map((meal) => ({
          mealType: meal.mealType,
          name: meal.name,
          // The API sends HH:MM:SS and an <input type="time"> wants HH:MM.
          scheduledTime: meal.scheduledTime?.slice(0, 5) ?? '',
          optional: meal.optional,
          instructions: meal.instructions ?? '',
          items: meal.items.map((item) => ({
            kind: item.recipeId ? 'recipe' : 'food',
            foodId: item.foodId ?? '',
            recipeId: item.recipeId ?? '',
            servingId: item.servingId ?? '',
            amount: String(item.amount),
            preparationNotes: item.preparationNotes ?? '',
            optional: item.optional,
            grams: item.grams,
            calories: item.totals?.calories,
          })),
        })),
      });
    }
  }
  return result;
}

interface FormValues {
  readonly name: string;
  readonly description: string;
  readonly objective: string;
  readonly startDate: string;
  readonly endDate: string;
  readonly kcalMin: string;
  readonly kcalMax: string;
  readonly proteinG: string;
  readonly carbsG: string;
  readonly fatG: string;
  readonly days: DayDraft[];
}

/**
 * What gets sent. Days with no meals and lines nobody filled in are left out —
 * seven empty days is what the form shows, not what somebody wrote.
 */
function toPayload(values: FormValues): NewPlan {
  return {
    name: values.name.trim(),
    description: blankToUndefined(values.description),
    objective: blankToUndefined(values.objective),
    startDate: blankToUndefined(values.startDate),
    endDate: blankToUndefined(values.endDate),
    targets: {
      kcalMin: numberOrNull(values.kcalMin),
      kcalMax: numberOrNull(values.kcalMax),
      proteinG: numberOrNull(values.proteinG),
      carbsG: numberOrNull(values.carbsG),
      fatG: numberOrNull(values.fatG),
    },
    days: values.days
      .map((day) => ({
        weekNumber: day.weekNumber,
        dayNumber: day.dayNumber,
        dayType: day.dayType === '' ? undefined : day.dayType,
        targets: {
          calories: numberOrNull(day.targetKcal),
          proteinG: numberOrNull(day.targetProteinG),
          carbsG: numberOrNull(day.targetCarbsG),
          fatG: numberOrNull(day.targetFatG),
        },
        notes: blankToUndefined(day.notes),
        meals: day.meals
          .map((meal) => ({
            mealType: meal.mealType,
            name: meal.name.trim(),
            scheduledTime: meal.scheduledTime === '' ? undefined : `${meal.scheduledTime}:00`,
            optional: meal.optional,
            instructions: blankToUndefined(meal.instructions),
            items: meal.items
              .filter(
                (item) =>
                  item.amount.trim() !== '' &&
                  ((item.kind === 'recipe' && item.recipeId !== '') ||
                    (item.kind === 'food' && item.foodId !== '')),
              )
              .map((item) =>
                item.kind === 'recipe'
                  ? {
                      recipeId: item.recipeId,
                      amount: Number(item.amount),
                      preparationNotes: blankToUndefined(item.preparationNotes),
                      optional: item.optional,
                    }
                  : {
                      foodId: item.foodId,
                      servingId: item.servingId === '' ? undefined : item.servingId,
                      amount: Number(item.amount),
                      preparationNotes: blankToUndefined(item.preparationNotes),
                      optional: item.optional,
                    },
              ),
          }))
          .filter(
            (meal) =>
              meal.name !== '' && (meal.items.length > 0 || meal.instructions !== undefined),
          ),
      }))
      .filter((day) => day.meals.length > 0),
  };
}

function numberField(value: number | null | undefined): string {
  return value === null || value === undefined ? '' : String(value);
}

function numberOrNull(value: string): number | null {
  return value.trim() === '' ? null : Number(value);
}

function blankToUndefined(value: string): string | undefined {
  return value.trim() === '' ? undefined : value.trim();
}
