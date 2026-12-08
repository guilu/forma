import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { useOptionalAuth } from '../auth/AuthContext';
import { Button } from '../components/Button';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { TextField } from '../components/FormField';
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
  deleteLoggedMeal,
  getDayConsumption,
  getNutritionDayByDate,
  getNutritionWeek,
  type DayConsumption,
  type LoggedEntry,
  type NutritionDay,
  type NutritionMeal,
  type NutritionWeek,
  type PlannedMealState,
} from '../api/nutrition';
import { LogMealForm } from './nutrition/LogMealForm';
import { AdminPage } from './AdminPage';
import { formatShortDate } from './dateLabel';
import { localIsoDate } from './localIsoDate';
import { usePlannedMealToggle } from './usePlannedMealToggle';
import { useCategoryDisplays } from './admin/useCategoryDisplays';
import styles from './NutritionPage.module.css';

/** Today's plan and the journal of actual consumption for the selected date. */
type State =
  | { readonly status: 'loading' }
  | { readonly status: 'error' }
  | { readonly status: 'empty' }
  | { readonly status: 'history' }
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
  const [today] = useState(() => localIsoDate(new Date()));
  const [date, setDate] = useState(today);

  const [logging, setLogging] = useState(false);
  const isToday = date === today;
  const label = formatShortDate(new Date(`${date}T00:00:00`));

  function changeDate(next: string) {
    setLogging(false);
    setDate(next);
  }

  return (
    <div className={styles.wrapper}>
      <header className={styles.header}>
        <div className={styles.titles}>
          <h1 className={styles.title}>
            {isToday ? 'Tu Nutrición de Hoy' : 'Diario de nutrición'}
          </h1>
          <p className={styles.subtitle}>{label}</p>
        </div>
        <Button variant="accent" type="button" onClick={() => setLogging(true)}>
          + Registrar
        </Button>
      </header>

      <div className={styles.dateControls}>
        <TextField
          id="nutrition-journal-date"
          type="date"
          label="Fecha del diario"
          max={today}
          value={date}
          onChange={(event) => {
            const next = event.target.value;
            if (next && next <= today) changeDate(next);
          }}
        />
        {!isToday && (
          <Button type="button" variant="secondary" onClick={() => changeDate(today)}>
            Volver a hoy
          </Button>
        )}
      </div>

      <NutritionDayView
        key={date}
        date={date}
        label={label}
        isToday={isToday}
        logging={logging}
        onCloseLog={() => setLogging(false)}
      />
    </div>
  );
}

interface NutritionDayViewProps {
  readonly date: string;
  readonly label: string;
  readonly isToday: boolean;
  readonly logging: boolean;
  readonly onCloseLog: () => void;
}

function NutritionDayView({ date, label, isToday, logging, onCloseLog }: NutritionDayViewProps) {
  const notify = useNotify();
  const auth = useOptionalAuth();
  const isAdmin = auth?.user?.role === 'ADMIN';
  const [retryToken, setRetryToken] = useState(0);
  const [state, setState] = useState<State>({ status: 'loading' });
  const [consumption, setConsumption] = useState<DayConsumption | undefined>(undefined);
  const [viewMode, setViewMode] = useState<'day' | 'week' | 'admin'>('day');
  const [editing, setEditing] = useState<LoggedEntry>();
  const [deleting, setDeleting] = useState<LoggedEntry>();
  const [deletePending, setDeletePending] = useState(false);
  const foodGroups = useCategoryDisplays('FOOD');

  const latestRead = useRef(0);
  const reloadConsumption = useCallback(() => {
    const read = ++latestRead.current;
    return getDayConsumption(date).then((day) => {
      if (read === latestRead.current) setConsumption(day);
      return day;
    });
  }, [date]);

  const { marking, toggle: toggleEaten } = usePlannedMealToggle(date, reloadConsumption);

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
        if (!isToday) {
          setState({ status: 'history' });
          return undefined;
        }
        if (!day?.dayType) {
          setState({ status: 'empty' });
          return undefined;
        }
        return getNutritionDayByDate(date);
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
  }, [isToday, reloadConsumption, retryToken]);

  function refreshJournal() {
    void reloadConsumption().catch(() => notify.error('No se pudo actualizar el resumen del día.'));
  }

  async function removeEntry() {
    if (!deleting || deletePending) return;
    setDeletePending(true);
    try {
      await deleteLoggedMeal(deleting.id);
      setDeleting(undefined);
      notify.success('Comida eliminada.');
      refreshJournal();
    } catch {
      setDeleting(undefined);
      notify.error('No se pudo eliminar la comida. Inténtalo de nuevo.');
    } finally {
      setDeletePending(false);
    }
  }

  return (
    <>
      <div role="tablist" aria-label="Vista de nutrición" className={styles.viewTabs}>
        <Chip semantics="tab" selected={viewMode === 'day'} onClick={() => setViewMode('day')}>
          {isToday ? 'Hoy' : 'Día'}
        </Chip>
        <Chip semantics="tab" selected={viewMode === 'week'} onClick={() => setViewMode('week')}>
          Semana
        </Chip>
        {isAdmin && (
          <Chip
            semantics="tab"
            selected={viewMode === 'admin'}
            onClick={() => setViewMode('admin')}
          >
            Administrar
          </Chip>
        )}
      </div>
      {viewMode === 'admin' && isAdmin ? (
        <AdminPage embedded />
      ) : viewMode === 'week' ? (
        <NutritionWeekView date={date} />
      ) : (
        renderContent(state, consumption, () => setRetryToken((token) => token + 1), {
          marking,
          onToggle: toggleEaten,
          glyphOf: foodGroups.glyph,
        })
      )}

      {viewMode !== 'admin' && consumption && (
        <Card title="Comidas registradas" headingLevel={2}>
          {consumption.entries.length === 0 ? (
            <p className={styles.subtitle}>Todavía no hay comidas registradas para este día.</p>
          ) : (
            <ul className={styles.journal}>
              {consumption.entries.map((entry) => (
                <li className={styles.journalEntry} key={entry.id}>
                  <div>
                    <strong>{entry.name}</strong>
                    <p className={styles.subtitle}>
                      {MEAL_LABELS[entry.mealType] ?? entry.mealType} · {measure(entry.kcal)} kcal
                    </p>
                  </div>
                  {(entry.editable || entry.deletable) && (
                    <div className={styles.journalActions}>
                      {entry.editable && (
                        <Button
                          type="button"
                          variant="secondary"
                          aria-label={`Editar ${entry.name}`}
                          onClick={() => setEditing(entry)}
                        >
                          Editar
                        </Button>
                      )}
                      <Button
                        type="button"
                        variant="ghost"
                        aria-label={`Eliminar ${entry.name}`}
                        onClick={() => setDeleting(entry)}
                      >
                        Eliminar
                      </Button>
                    </div>
                  )}
                </li>
              ))}
            </ul>
          )}
        </Card>
      )}

      {/* El único acceso a los planes: no está en la navegación lateral, así que quitarlo de aquí
          los dejaría inalcanzables. */}
      <Link className={styles.plansLink} to="/app/nutrition/plans">
        Editar mis planes
      </Link>

      {(logging || editing) && (
        <Modal
          title={editing ? 'Editar comida' : 'Registrar comida'}
          onClose={() => {
            onCloseLog();
            setEditing(undefined);
          }}
        >
          <LogMealForm
            date={date}
            entry={editing}
            plannedMeals={isToday ? (consumption?.plannedMeals ?? []) : []}
            onCancel={() => {
              onCloseLog();
              setEditing(undefined);
            }}
            onLogged={() => {
              onCloseLog();
              setEditing(undefined);
              refreshJournal();
            }}
          />
        </Modal>
      )}

      {deleting && (
        <ConfirmDialog
          title="Eliminar comida"
          message={`Se eliminará «${deleting.name}» del diario del ${label}.`}
          confirmLabel="Eliminar"
          pending={deletePending}
          onCancel={() => {
            if (!deletePending) setDeleting(undefined);
          }}
          onConfirm={() => void removeEntry()}
        />
      )}
    </>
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
  /** The glyph each food group is drawn with, as edited in Administrar. */
  readonly glyphOf: GlyphLookup;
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

  if (state.status === 'history' || state.status === 'empty') {
    return (
      <>
        {consumption && (state.status === 'history' || consumption.entries.length > 0) && (
          <Card title="Calorías y macros" headingLevel={2}>
            <DayProgress consumed={consumption.consumed} target={null} />
          </Card>
        )}
        {state.status === 'empty' && <NoPlanEmptyState />}
      </>
    );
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
                glyphOf={actions.glyphOf}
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
  glyphOf,
  state,
  marking,
  onMark,
}: {
  readonly meal: NutritionMeal;
  readonly glyphOf: GlyphLookup;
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
  const glyphs = mealGlyphs(meal.items, glyphOf);

  return (
    <article className={eaten ? `${styles.mealCard} ${styles.mealDone}` : styles.mealCard}>
      {/* Sin foto: ningún endpoint la tiene. En su lugar, los glifos de los grupos de alimento
          de la comida, que son datos editables en Administrar y no un dibujo fijo aquí. */}
      <span
        className={styles.mealPhoto}
        data-count={glyphs.length === 0 ? 1 : glyphs.length}
        aria-hidden="true"
      >
        {glyphs.length === 0 ? (
          <span className={styles.mealGlyph}>
            <Icon name="nutrition" size={22} />
          </span>
        ) : (
          glyphs.map((glyph) => (
            <span key={glyph} className={styles.mealGlyph}>
              {glyph}
            </span>
          ))
        )}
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
      </div>
      <p className={styles.mealKcal}>
        <span className={styles.mealKcalValue}>{measure(meal.totals.calories)}</span>
        <span className={styles.mealKcalUnit}>kcal</span>
      </p>
      <MealMacros totals={meal.totals} targets={meal.targets} />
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

type GlyphLookup = (code: string | undefined, fallback: string) => string;

/** At most three: past that the frame is a smudge, and the list beside it already names them all. */
const MAX_MEAL_GLYPHS = 3;

/**
 * The distinct glyphs of a meal's food groups, in the order its lines name them. A line with no
 * group, or a group with no glyph, adds nothing rather than a placeholder.
 */
function mealGlyphs(items: readonly NutritionMeal['items'][number][], glyphOf: GlyphLookup) {
  const glyphs: string[] = [];
  for (const item of items) {
    const glyph = glyphOf(item.foodGroup, '');
    if (glyph && !glyphs.includes(glyph)) glyphs.push(glyph);
    if (glyphs.length === MAX_MEAL_GLYPHS) break;
  }
  return glyphs;
}

const MEAL_MACROS = [
  { key: 'proteinG', short: 'P', label: 'Proteínas', kcalPerGram: 4, className: 'macroProtein' },
  { key: 'carbsG', short: 'C', label: 'Carbohidratos', kcalPerGram: 4, className: 'macroCarbs' },
  { key: 'fatG', short: 'G', label: 'Grasas', kcalPerGram: 9, className: 'macroFat' },
] as const;

/**
 * A meal's three macros, each with a bar for its share of the meal's energy.
 *
 * <p>The share, not progress against a target: most meals have no target of their own, and a bar
 * that meant "of the goal" on one card and "of the meal" on the next would say two things in the
 * same shape. Progress against the day's target is what the rings above are for. When the meal
 * does set a target, it is printed beside the figure.
 */
function MealMacros({
  totals,
  targets,
}: {
  readonly totals: NutritionMeal['totals'];
  readonly targets: NutritionMeal['targets'];
}) {
  const energy = MEAL_MACROS.reduce((sum, m) => sum + totals[m.key] * m.kcalPerGram, 0);
  return (
    <ul className={styles.mealMacros} aria-label="Reparto de macros de la comida">
      {MEAL_MACROS.map((macro) => {
        const share = energy > 0 ? (totals[macro.key] * macro.kcalPerGram) / energy : 0;
        const target = targets?.[macro.key];
        return (
          <li key={macro.key} className={`${styles.mealMacro} ${styles[macro.className]}`}>
            <span className={styles.mealMacroName}>
              <span aria-hidden="true">{macro.short}</span>
              <span className={styles.srOnly}>{macro.label}</span>
            </span>
            <span className={styles.mealMacroValue}>
              {measure(totals[macro.key])} g
              {target != null && (
                <span className={styles.mealMacroGoal}> / {measure(target)} g</span>
              )}
            </span>
            <span className={styles.mealMacroBar} aria-hidden="true">
              <span style={{ width: `${Math.round(share * 100)}%` }} />
            </span>
          </li>
        );
      })}
    </ul>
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
