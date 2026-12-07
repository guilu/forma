import { useState } from 'react';
import { ApiRequestError } from '../../api/client';
import type { NutritionPlan, PlanItem } from '../../api/plans';
import { Button } from '../../components/Button';
import { SelectField } from '../../components/FormField';
import { measure } from '../../format/measures';
import styles from '../PlansPage.module.css';

const WEEKDAYS = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];

interface Props {
  readonly plan: NutritionPlan;
  readonly onActivate: () => Promise<void>;
  readonly onEdit?: () => void;
}

export function PlanReview({ plan, onActivate, onEdit }: Props) {
  const weeks = [...new Set(plan.days.map((day) => day.weekNumber))].sort((a, b) => a - b);
  const [week, setWeek] = useState(weeks[0]);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string>();

  async function activate() {
    setPending(true);
    setError(undefined);
    try {
      await onActivate();
    } catch (error_) {
      setError(error_ instanceof ApiRequestError ? error_.message : 'No se pudo activar el plan.');
      setPending(false);
    }
  }

  return (
    <div className={styles.wrapper}>
      {plan.description && <p className={styles.description}>{plan.description}</p>}
      <SelectField
        id="plan-review-week"
        label="Semana del plan"
        value={week ?? ''}
        onChange={(event) => setWeek(Number(event.target.value))}
      >
        {weeks.map((number) => (
          <option value={number} key={number}>
            Semana {number}
          </option>
        ))}
      </SelectField>
      {plan.days
        .filter((day) => day.weekNumber === week)
        .map((day) => {
          const targetKcal = day.effectiveTargets?.calories ?? day.targets.calories;
          const deltaKcal =
            day.totals && targetKcal != null ? Math.round(day.totals.calories - targetKcal) : null;
          return (
            <details className={styles.reviewDay} key={`${day.weekNumber}-${day.dayNumber}`}>
              <summary>
                {WEEKDAYS[day.dayNumber - 1]}
                {day.totals && ` · ${measure(day.totals.calories)} kcal`}
                {targetKcal != null && ` / ${measure(targetKcal)} kcal obj.`}
                {deltaKcal != null &&
                  deltaKcal !== 0 &&
                  ` (${deltaKcal > 0 ? '+' : ''}${deltaKcal} kcal)`}
              </summary>
              {day.totals && (
                <p className={styles.description}>
                  Macros: P {measure(day.totals.proteinG)}g
                  {day.effectiveTargets?.proteinG != null &&
                    ` / ${measure(day.effectiveTargets.proteinG)}g`}{' '}
                  · C {measure(day.totals.carbsG)}g
                  {day.effectiveTargets?.carbsG != null &&
                    ` / ${measure(day.effectiveTargets.carbsG)}g`}{' '}
                  · G {measure(day.totals.fatG)}g
                  {day.effectiveTargets?.fatG != null &&
                    ` / ${measure(day.effectiveTargets.fatG)}g`}
                </p>
              )}
              {day.notes && <p>{day.notes}</p>}
              {day.meals.map((meal) => (
                <div key={meal.id}>
                  <h3>{meal.name}</h3>
                  {meal.instructions && <p>{meal.instructions}</p>}
                  {meal.items.length > 0 && (
                    <ul>
                      {meal.items.map((item) => (
                        <li key={item.id}>
                          {item.label ?? 'Alimento del catálogo'} · {itemQuantity(item)}
                          {item.preparationNotes && ` · ${item.preparationNotes}`}
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              ))}
            </details>
          );
        })}
      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}
      {(plan.status === 'DRAFT' || onEdit) && (
        <div className={styles.actions}>
          {plan.status === 'DRAFT' && (
            <Button type="button" loading={pending} onClick={() => void activate()}>
              Seguir este plan
            </Button>
          )}
          {onEdit && (
            <Button type="button" variant="secondary" onClick={onEdit}>
              Editar plan
            </Button>
          )}
        </div>
      )}
    </div>
  );
}

function itemQuantity(item: PlanItem): string {
  if (!item.recipeId) {
    return `${measure(item.grams)} g`;
  }
  const unit = item.amount === 1 ? 'ración' : 'raciones';
  return `${measure(item.amount)} ${unit}`;
}
