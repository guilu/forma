import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { Chip } from '../components/Chip';
import { NutritionRings, RING_ARCS } from '../components/NutritionRings';
import { measure, grams } from '../format/measures';
import { NoPlanEmptyState } from '../components/NoPlanEmptyState';
import { ErrorState } from '../components/ErrorState';
import { Icon } from '../components/Icon';
import { LoadingState } from '../components/LoadingState';
import { Modal } from '../components/Modal';
import { useNotify } from '../components/NotificationProvider';
import {
  getDayConsumption,
  getNutritionDayByDate,
  getNutritionWeek,
  type DayConsumption,
  type NutritionDay,
  type NutritionMeal,
  type NutritionWeek,
  type PlannedMealState,
} from '../api/nutrition';
import { LogMealForm } from './nutrition/LogMealForm';
import { formatShortDate } from './dateLabel';
import { localIsoDate } from './localIsoDate';
import { usePlannedMealToggle } from './usePlannedMealToggle';
import styles from './NutritionPage.module.css';

/**
 * Nutrition, for today.
 *
 * <p>The page used to ask two questions at once and let the answers sit side by side: a "what have
 * you eaten" card fed by the date-based consumption endpoint, and a day-type selector
 * (Carrera/Fuerza/Descanso) feeding a separate view of the plan. They were free to disagree, and
 * did — the card showed today's target while the block below it swore there was no plan.
 *
 * <p>Now there is one question — <b>today</b> — and the two endpoints answer different halves of
 * it. The consumption read model already knows which KIND of day today is (it resolves the date
 * through the shared training-day policy), so the plan side is asked for that kind instead of for
 * whatever a selector happened to point at. The selector is gone: it let you read Tuesday's food on
 * a Thursday, which is not something a screen called "today" should offer.
 *
 * <ul>
 *   <li>consumption — calories and macros EATEN, the target they are measured against, and the
 *       state of each planned meal;
 *   <li>the plan's day — the meals themselves and what each one comes to.
 * </ul>
 *
 * <p><b>No meal photographs.</b> The mockup shows one per meal and no endpoint carries image data —
 * not the plan, not the food catalog, not recipes. The frame stays with the nutrition glyph in it
 * rather than filled with a stock photo of a dish nobody cooked.
 */
type State =
  | { readonly status: 'loading' }
  | { readonly status: 'error' }
  | { readonly status: 'empty' }
  | { readonly status: 'ready'; readonly day: NutritionDay };

const MEAL_LABELS: Record<string, string> = {
  BREAKFAST: 'Desayuno',
  MID_MORNING: 'Media mañana',
  LUNCH: 'Comida',
  SNACK: 'Merienda',
  PRE_WORKOUT: 'Pre-entreno',
  POST_WORKOUT: 'Post-entreno',
  DINNER: 'Cena',
};

export function NutritionPage() {
  const notify = useNotify();
  // Read once per mounted page: both endpoints and the label share a date, without freezing
  // "today" at module-import time for the lifetime of the browser tab.
  const [today] = useState(() => new Date());
  const todayIso = localIsoDate(today);
  const todayLabel = formatShortDate(today);
  const [retryToken, setRetryToken] = useState(0);
  const [state, setState] = useState<State>({ status: 'loading' });
  const [consumption, setConsumption] = useState<DayConsumption | undefined>(undefined);
  const [logging, setLogging] = useState(false);
  const [viewMode, setViewMode] = useState<'day' | 'week'>('day');

  const reloadConsumption = useCallback(() => {
    return getDayConsumption(todayIso).then((day) => {
      setConsumption(day);
      return day;
    });
  }, [todayIso]);

  const { marking, toggle: toggleEaten } = usePlannedMealToggle(todayIso, reloadConsumption);

  /*
   * El plan se pide para el tipo de día que dice el servidor, así que las dos mitades hablan del
   * mismo día. Encadenado y no en paralelo por eso mismo: la segunda petición necesita la respuesta
   * de la primera, y adivinarla aquí metería la política de tipos de día en el navegador.
   */
  useEffect(() => {
    let active = true;
    setState({ status: 'loading' });
    reloadConsumption()
      .then((day) => {
        if (!active) {
          return undefined;
        }
        if (!day?.dayType) {
          setState({ status: 'empty' });
          return undefined;
        }
        return getNutritionDayByDate(todayIso);
      })
      .then((day) => {
        if (active && day) {
          setState(day.meals.length === 0 ? { status: 'empty' } : { status: 'ready', day });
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
  }, [reloadConsumption, retryToken, todayIso]);

  return (
    <div className={styles.wrapper}>
      <header className={styles.header}>
        <div className={styles.titles}>
          <h1 className={styles.title}>
            {viewMode === 'week' ? 'Menú semanal' : 'Tu Nutrición de Hoy'}
          </h1>
          <p className={styles.subtitle}>{todayLabel} · Sigue el plan para alcanzar tu objetivo.</p>
        </div>
        <Button variant="accent" type="button" onClick={() => setLogging(true)}>
          + Registrar
        </Button>
      </header>

      <div role="tablist" aria-label="Vista de nutrición" className={styles.viewTabs}>
        <Chip semantics="tab" selected={viewMode === 'day'} onClick={() => setViewMode('day')}>
          Hoy
        </Chip>
        <Chip semantics="tab" selected={viewMode === 'week'} onClick={() => setViewMode('week')}>
          Semana
        </Chip>
      </div>

      {viewMode === 'week' ? (
        <NutritionWeekView date={todayIso} />
      ) : (
        renderContent(state, consumption, () => setRetryToken((token) => token + 1), {
          marking,
          onToggle: toggleEaten,
        })
      )}

      {/* El único acceso a los planes: no está en la navegación lateral, así que quitarlo de aquí
          los dejaría inalcanzables. */}
      <Link className={styles.plansLink} to="/app/nutrition/plans">
        Editar mis planes
      </Link>

      {logging && (
        <Modal title="Registrar comida" onClose={() => setLogging(false)}>
          <LogMealForm
            date={todayIso}
            plannedMeals={consumption?.plannedMeals ?? []}
            onCancel={() => setLogging(false)}
            onLogged={() => {
              setLogging(false);
              void reloadConsumption().catch(() =>
                notify.error('No se pudo actualizar el resumen del día.'),
              );
            }}
          />
        </Modal>
      )}
    </div>
  );
}

/** Sin tildes, sin mayúsculas y sin espacios de sobra, para comparar «Media mañana» con «MEDIA MAÑANA». */
function plain(text: string): string {
  return text.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().trim();
}

/**
 * El nombre de una comida cuando merece uno.
 *
 * <p>El plan transcrito del Excel llama a cada comida por su tipo: la del desayuno se llama
 * «Desayuno». Puesta bajo la etiqueta del tipo salía dos veces la misma palabra. Cuando el nombre
 * no añade nada, devuelve null para que se use la etiqueta del tipo como fallback (FOR-728 D7).
 *
 * <p>Un plan que SÍ nombre sus comidas —«Bowl de yogur proteico y fruta»— conserva su nombre: lo
 * escribió alguien y dice más que la lista de la compra de ese plato.
 */
function titleOf(meal: NutritionMeal): string | null {
  const namesTheType = plain(meal.name) === plain(MEAL_LABELS[meal.mealType] ?? meal.mealType);
  return namesTheType ? null : meal.name;
}

interface MealActions {
  /** The meal whose request is in flight, so only its own control shows the wait. */
  readonly marking: ReadonlySet<string>;
  readonly onToggle: (meal: NutritionMeal, eaten: boolean) => void;
}

function renderContent(
  state: State,
  consumption: DayConsumption | undefined,
  retry: () => void,
  actions: MealActions,
) {
  if (state.status === 'loading') {
    return <LoadingState message="Cargando tu día de nutrición…" />;
  }

  if (state.status === 'error') {
    return (
      <ErrorState
        message="No se pudo cargar tu día de nutrición. Inténtalo de nuevo más tarde."
        onRetry={retry}
      />
    );
  }

  if (state.status === 'empty') {
    return <NoPlanEmptyState />;
  }

  const consumed = consumption?.consumed;
  const target = consumption?.target ?? null;
  const states = new Map(consumption?.plannedMeals.map((meal) => [meal.id, meal.state]) ?? []);
  const eaten = state.day.meals.filter((meal) => states.get(meal.id) === 'EATEN').length;

  return (
    <>
      <section className={styles.summary} aria-label="Resumen del día">
        {/* One card, because one set of rings answers both halves: the outer ring is the day's
            calories and the three inside are the macros. Two cards meant drawing the same day
            twice and letting the two drawings drift apart. */}
        <Card title="Calorías y macros" headingLevel={2}>
          <DayProgress consumed={consumed} target={target} />
        </Card>
      </section>

      {/* `role="region"` is explicit (not just the implicit landmark of a labelled <section>)
          because the day-notes test below queries it via `getByRole('region', ...)` to scope
          its assertion to this section (FOR-728 review finding #7/#11). */}
      <section className={styles.meals} role="region" aria-label="Comidas de hoy">
        <div className={styles.mealsHead}>
          <h2 className={styles.mealsTitle}>Comidas de Hoy</h2>
          <p className={styles.mealsCount}>
            {eaten} de {state.day.meals.length} completadas
          </p>
        </div>
        <ol className={styles.mealList}>
          {state.day.meals.map((meal) => (
            <li key={meal.id}>
              <MealCard
                meal={meal}
                state={states.get(meal.id)}
                marking={actions.marking.has(meal.id)}
                onMark={() => actions.onToggle(meal, states.get(meal.id) === 'EATEN')}
              />
            </li>
          ))}
        </ol>
        {state.day.notes && <p className={styles.dayNotes}>{state.day.notes}</p>}
      </section>
    </>
  );
}

/** Nothing eaten yet reads as zeroes, not as a missing card: the day starts at zero. */
const NOTHING_EATEN = { kcal: 0, proteinG: 0, carbsG: 0, fatG: 0 };

/**
 * Today's calories and macros, eaten against target.
 *
 * <p>Both figures are the server's. A target of `null` means the plan sets none, and then the ring
 * stays empty rather than being drawn against an invented maximum — a ring needs a ceiling, and
 * the only one available would have been made up here (FOR-134).
 *
 * <p>The colour beside each name is the colour of its ring, and it only ever repeats what the
 * label already says: the name in text is what holds when colour does not arrive (colour
 * blindness, high contrast, print).
 */
function DayProgress({
  consumed,
  target,
}: {
  readonly consumed: DayConsumption['consumed'] | undefined;
  readonly target: DayConsumption['target'];
}) {
  const eaten = consumed ?? NOTHING_EATEN;
  const remaining = target === null ? null : Math.max(target.kcal - eaten.kcal, 0);

  return (
    <div className={styles.dayProgress}>
      <NutritionRings consumed={eaten} target={target} size="11rem" />
      <ul className={styles.macros}>
        {RING_ARCS.map((arc) => {
          const goal = target?.[arc.key] ?? null;
          const unit = arc.key === 'kcal' ? 'kcal' : 'g';
          return (
            <li key={arc.key} className={styles.macro}>
              <span className={styles.macroName}>
                <span
                  className={styles.macroDot}
                  style={{ background: arc.color }}
                  aria-hidden="true"
                />
                {arc.key === 'kcal' ? 'Calorías' : arc.label}
              </span>
              <span className={styles.macroValue}>
                {measure(eaten[arc.key])} {unit}
                {goal !== null && (
                  <span className={styles.macroGoal}>
                    {' '}
                    / {measure(goal)} {unit}
                  </span>
                )}
              </span>
              {/* Lo que falta, no lo que suma el plan. Un guion cuando nadie ha fijado objetivo,
                  que no es lo mismo que no quedar nada. */}
              {arc.key === 'kcal' && (
                <span className={styles.macroNote}>
                  {remaining === null ? 'Sin objetivo' : `Te quedan ${measure(remaining)} kcal`}
                </span>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}

/**
 * One meal of the plan, with the answer to "have you had it?".
 *
 * <p>A real checkbox and not a styled div: it says what it is to a screen reader and takes a
 * keyboard without any of that being rebuilt worse here. Ticking logs the planned meal; unticking
 * removes the owner/date-scoped persisted answer and reloads the server read model.
 */
function MealCard({
  meal,
  state,
  marking,
  onMark,
}: {
  readonly meal: NutritionMeal;
  readonly state: PlannedMealState['state'] | undefined;
  readonly marking: boolean;
  readonly onMark: () => void;
}) {
  const eaten = state === 'EATEN';
  const mealTypeLabel = MEAL_LABELS[meal.mealType] ?? meal.mealType;
  const mealTitle = titleOf(meal);
  const title = mealTitle ?? mealTypeLabel;
  // Hide the type line when it would duplicate the h3 heading (FOR-728 D7).
  const showTypeLine = mealTitle !== null;

  return (
    <article className={eaten ? `${styles.mealCard} ${styles.mealDone}` : styles.mealCard}>
      {/* Sin foto: ningún endpoint la tiene. El marco se queda con el glifo. */}
      <span className={styles.mealPhoto} aria-hidden="true">
        <Icon name="nutrition" size={22} />
      </span>
      <div className={styles.mealBody}>
        {showTypeLine && <p className={styles.mealType}>{mealTypeLabel}</p>}
        <div className={styles.mealTitleRow}>
          <h3 className={styles.mealName}>{title}</h3>
          {meal.optional && <span className={styles.mealOptional}> · opcional</span>}
        </div>
        {meal.instructions && (
          <p className={styles.mealInstructions} data-testid="meal-instructions">
            {meal.instructions}
          </p>
        )}
        <ul className={styles.itemList}>
          {meal.items.map((item, idx) => (
            <li key={`${item.food}-${idx}`} className={styles.item}>
              {item.unresolved ? (
                // El id ausente (slug del catálogo o UUID de receta) no dice nada a quien lee el
                // plan; se guarda en `title` para depurar, no como texto visible (FOR-728 D5,
                // review finding #5).
                <span className={styles.itemFood} title={item.unresolved}>
                  Alimento no disponible
                </span>
              ) : (
                <span className={styles.itemFood}>
                  {item.food} {grams(item.quantityG)}
                </span>
              )}
              {item.preparationNotes && (
                <span className={styles.itemNote}>{item.preparationNotes}</span>
              )}
            </li>
          ))}
        </ul>
        <p className={styles.chips}>
          <span className={styles.chipKcal}>{meal.totals.calories} kcal</span>
          <span className={`${styles.chip} ${styles.chipProtein}`}>{meal.totals.proteinG}g P</span>
          <span className={`${styles.chip} ${styles.chipCarbs}`}>{meal.totals.carbsG}g C</span>
          <span className={`${styles.chip} ${styles.chipFat}`}>{meal.totals.fatG}g G</span>
        </p>
      </div>
      <label className={styles.check}>
        <input
          type="checkbox"
          className={styles.checkInput}
          checked={eaten}
          disabled={marking}
          onChange={onMark}
        />
        <span className={styles.checkMark} aria-hidden="true">
          {eaten && <Icon name="check" size={16} />}
        </span>
        <span className={styles.checkLabel}>
          {marking
            ? `Actualizando ${meal.name}`
            : eaten
              ? `Desmarcar ${meal.name} como hecha`
              : `Marcar ${meal.name} como hecha`}
        </span>
      </label>
    </article>
  );
}

const WEEKDAY_NAMES = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];
const DAY_TYPE_LABELS: Record<string, string> = {
  RUNNING: 'Carrera',
  STRENGTH: 'Fuerza',
  REST: 'Descanso',
};

function NutritionWeekView({ date }: { readonly date: string }) {
  const [week, setWeek] = useState<NutritionWeek>();
  const [status, setStatus] = useState<'loading' | 'error' | 'ready'>('loading');

  useEffect(() => {
    let active = true;
    setStatus('loading');
    getNutritionWeek(date)
      .then((data) => {
        if (active) {
          setWeek(data);
          setStatus('ready');
        }
      })
      .catch(() => {
        if (active) setStatus('error');
      });
    return () => {
      active = false;
    };
  }, [date]);

  if (status === 'loading') {
    return <LoadingState message="Cargando el menú semanal…" />;
  }
  if (status === 'error' || !week) {
    return <ErrorState message="No se pudo cargar el menú de esta semana." />;
  }
  if (week.days.length === 0) {
    return <NoPlanEmptyState />;
  }

  return (
    <section className={styles.meals} aria-label="Menú semanal">
      <div className={styles.mealsHead}>
        <h2 className={styles.mealsTitle}>
          {week.weekNumber ? `Semana ${week.weekNumber} del plan` : 'Menú de la semana'}
        </h2>
        <p className={styles.mealsCount}>{week.days.length} días</p>
      </div>
      <ol className={styles.mealList}>
        {week.days.map((entry) => {
          const dayLabel = WEEKDAY_NAMES[entry.dayNumber - 1] ?? `Día ${entry.dayNumber}`;
          const typeLabel = DAY_TYPE_LABELS[entry.day.type] ?? entry.day.type;
          const targetKcal = entry.day.targets?.calories ?? 0;
          const totalKcal = entry.day.totals?.calories ?? 0;
          return (
            <li key={`${entry.weekNumber}-${entry.dayNumber}`}>
              <Card>
                <div className={styles.weekDayHeader}>
                  <div>
                    <h3 className={styles.mealName}>
                      {dayLabel} · {typeLabel}
                    </h3>
                    <p className={styles.subtitle}>
                      {measure(totalKcal)} kcal
                      {targetKcal > 0 ? ` / ${measure(targetKcal)} kcal objetivo` : ''} · P{' '}
                      {measure(entry.day.totals.proteinG)}g · C {measure(entry.day.totals.carbsG)}g
                      · G {measure(entry.day.totals.fatG)}g
                    </p>
                  </div>
                </div>
                {entry.day.notes && <p className={styles.dayNotes}>{entry.day.notes}</p>}
                <ul className={styles.itemList}>
                  {entry.day.meals.map((meal) => (
                    <li key={meal.id} className={styles.item}>
                      <span className={styles.itemFood}>
                        <strong>{MEAL_LABELS[meal.mealType] ?? meal.mealType}:</strong>{' '}
                        {meal.items.length > 0
                          ? meal.items.map((it) => `${it.food} ${grams(it.quantityG)}`).join(', ')
                          : (meal.instructions ?? meal.name)}
                      </span>
                      <span className={styles.itemNote}>{measure(meal.totals.calories)} kcal</span>
                    </li>
                  ))}
                </ul>
              </Card>
            </li>
          );
        })}
      </ol>
    </section>
  );
}
