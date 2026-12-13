import { useState } from 'react';
import type { WorkoutItem } from '../../api/training';
import { Button } from '../../components/Button';
import { Icon } from '../../components/Icon';
import { Modal } from '../../components/Modal';
import { repTarget } from '../trainingPrescription';
import { ExerciseImage } from './ExerciseImage';
import { previousWeight, setKey, type SetEntries, type SetEntry } from './setEntries';
import styles from './ExerciseSetModal.module.css';

const WEIGHT_STEP = 2.5;
const REPS_STEP = 1;

type Field = 'weight' | 'reps';

interface ExerciseSetModalProps {
  readonly item: WorkoutItem;
  /** 0-based position of `item` in the session, for "Ejercicio 2 de 5". */
  readonly position: number;
  readonly total: number;
  readonly entries: SetEntries;
  readonly disabled: boolean;
  readonly restSeconds: number;
  readonly onChange: (item: WorkoutItem, setNumber: number, field: Field, value: string) => void;
  readonly onCommit: (item: WorkoutItem, setNumber: number) => void;
  /** Ticks a set. `weight` is what the stepper showed, which may be a value carried
   * over from the previous set rather than one typed into this one. */
  readonly onComplete: (item: WorkoutItem, setNumber: number, weight: string) => void;
  readonly onReopen: (item: WorkoutItem, setNumber: number) => void;
  readonly next?: { readonly name: string; readonly open: () => void };
  readonly onClose: () => void;
}

function formatTimer(totalSeconds: number): string {
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${String(seconds).padStart(2, '0')}`;
}

function stepValue(raw: string, fallback: string, delta: number): string {
  const base = Number(raw || fallback || 0);
  const next = Math.max(0, (Number.isNaN(base) ? 0 : base) + delta);
  return String(Math.round(next * 100) / 100);
}

function setSummary(entry: SetEntry): string {
  if (entry.weight) return `${entry.weight} kg × ${entry.reps || '—'}`;
  return `${entry.reps || '—'} reps`;
}

/**
 * Logs one exercise a set at a time (proposal B of the session redesign).
 *
 * <p>The page used to print every exercise's whole set table at once; this
 * dialog shows only the set that comes next, with large −/+ steppers that start
 * from the last weight used, so most sets are logged with two taps and no
 * keyboard. Completing a set starts the page's rest countdown. Sets already
 * done stay below as chips, and tapping one reopens it to correct it.
 *
 * <p>It owns no set data: the page keeps the entries and persists them, this
 * only decides which set is on screen.
 */
export function ExerciseSetModal({
  item,
  position,
  total,
  entries,
  disabled,
  restSeconds,
  onChange,
  onCommit,
  onComplete,
  onReopen,
  next,
  onClose,
}: ExerciseSetModalProps) {
  const [selected, setSelected] = useState<number>();
  const setNumbers = Array.from({ length: item.sets }, (_, index) => index + 1);
  const entryOf = (setNumber: number) => entries[setKey(item.exerciseId, setNumber)];
  const firstPending = setNumbers.find((setNumber) => !entryOf(setNumber).done);
  const active =
    selected !== undefined && !entryOf(selected).done ? selected : (firstPending ?? undefined);
  const doneSets = setNumbers.filter((setNumber) => entryOf(setNumber).done);
  const repsLabel = item.repScheme === 'TIME_HOLD' ? 'Segundos' : 'Repeticiones';

  return (
    <Modal title={item.exerciseName} onClose={onClose} placement="sheet">
      <div className={styles.body}>
        <div className={styles.identity}>
          <ExerciseImage exerciseId={item.exerciseId} className={styles.image} />
          <p className={styles.meta}>
            Ejercicio {position + 1} de {total} · RIR {item.rir} · Descanso {item.restSeconds} s
          </p>
        </div>

        <ol
          className={styles.segments}
          aria-label={`${doneSets.length} de ${item.sets} series hechas`}
        >
          {setNumbers.map((setNumber) => (
            <li
              key={setNumber}
              data-state={
                entryOf(setNumber).done ? 'done' : setNumber === active ? 'current' : 'pending'
              }
            />
          ))}
        </ol>

        {restSeconds > 0 && (
          <p className={styles.rest} role="status">
            <Icon name="clock" size={17} /> Descanso
            <strong>{formatTimer(restSeconds)}</strong>
          </p>
        )}

        {active !== undefined ? (
          <ActiveSet
            key={active}
            item={item}
            setNumber={active}
            entry={entryOf(active)}
            carriedWeight={previousWeight(entries, item.exerciseId, active)}
            repsLabel={repsLabel}
            disabled={disabled}
            onChange={onChange}
            onCommit={onCommit}
            onComplete={(weight) => {
              setSelected(undefined);
              onComplete(item, active, weight);
            }}
          />
        ) : (
          <div className={styles.finished}>
            <Icon name="checkCircle" size={28} />
            <strong>Ejercicio completado</strong>
            {next && (
              <Button type="button" onClick={next.open}>
                Siguiente: {next.name}
                <Icon name="arrowRight" size={17} />
              </Button>
            )}
          </div>
        )}

        {doneSets.length > 0 && (
          <div className={styles.done}>
            <span className={styles.doneLabel}>Hechas</span>
            <ul>
              {doneSets.map((setNumber) => (
                <li key={setNumber}>
                  <button
                    type="button"
                    disabled={disabled}
                    aria-label={`Reabrir ${item.exerciseName}, serie ${setNumber}`}
                    onClick={() => {
                      setSelected(setNumber);
                      onReopen(item, setNumber);
                    }}
                  >
                    {setNumber} · {setSummary(entryOf(setNumber))}
                    <Icon name="check" size={14} />
                  </button>
                </li>
              ))}
            </ul>
          </div>
        )}

        {next && active !== undefined && (
          <button type="button" className={styles.skip} onClick={next.open}>
            Ir a {next.name}
          </button>
        )}
      </div>
    </Modal>
  );
}

function ActiveSet({
  item,
  setNumber,
  entry,
  carriedWeight,
  repsLabel,
  disabled,
  onChange,
  onCommit,
  onComplete,
}: {
  readonly item: WorkoutItem;
  readonly setNumber: number;
  readonly entry: SetEntry;
  readonly carriedWeight: string;
  readonly repsLabel: string;
  readonly disabled: boolean;
  readonly onChange: (item: WorkoutItem, setNumber: number, field: Field, value: string) => void;
  readonly onCommit: (item: WorkoutItem, setNumber: number) => void;
  readonly onComplete: (weight: string) => void;
}) {
  const unit = item.repScheme === 'RANGE' ? ' reps' : '';
  const shownWeight = entry.weight || carriedWeight;

  return (
    <section className={styles.active} aria-label={`Serie ${setNumber} de ${item.sets}`}>
      <h3>
        Serie {setNumber} de {item.sets}
      </h3>
      <p className={styles.target}>
        Objetivo: {repTarget(item)}
        {unit}
        {carriedWeight && ` · serie anterior ${carriedWeight} kg`}
      </p>
      <div className={styles.steppers}>
        <Stepper
          label="Peso (kg)"
          inputLabel={`Peso, ${item.exerciseName}, serie ${setNumber}`}
          value={entry.weight}
          placeholder={carriedWeight || '0'}
          step={WEIGHT_STEP}
          inputStep="0.5"
          disabled={disabled}
          onChange={(value) => onChange(item, setNumber, 'weight', value)}
          onCommit={() => onCommit(item, setNumber)}
        />
        <Stepper
          label={repsLabel}
          inputLabel={`${repsLabel}, ${item.exerciseName}, serie ${setNumber}`}
          value={entry.reps}
          placeholder={repTarget(item)}
          step={REPS_STEP}
          inputStep="1"
          disabled={disabled}
          onChange={(value) => onChange(item, setNumber, 'reps', value)}
          onCommit={() => onCommit(item, setNumber)}
        />
      </div>
      <Button
        type="button"
        className={styles.complete}
        disabled={disabled}
        onClick={() => onComplete(shownWeight)}
      >
        <Icon name="checkCircle" size={18} /> Completar serie {setNumber}
      </Button>
    </section>
  );
}

function Stepper({
  label,
  inputLabel,
  value,
  placeholder,
  step,
  inputStep,
  disabled,
  onChange,
  onCommit,
}: {
  readonly label: string;
  readonly inputLabel: string;
  readonly value: string;
  readonly placeholder: string;
  readonly step: number;
  readonly inputStep: string;
  readonly disabled: boolean;
  readonly onChange: (value: string) => void;
  readonly onCommit: () => void;
}) {
  // A placeholder that is not a number ("AMRAP", "45 s") cannot seed the stepper.
  const seed = Number.isNaN(Number(placeholder)) ? '' : placeholder;
  return (
    <div className={styles.stepper}>
      <span className={styles.stepperLabel}>{label}</span>
      <div className={styles.stepperRow}>
        <button
          type="button"
          aria-label={`Restar ${label.toLocaleLowerCase('es-ES')}`}
          disabled={disabled}
          onClick={() => onChange(stepValue(value, seed, -step))}
        >
          −
        </button>
        <input
          type="number"
          inputMode="decimal"
          min="0"
          step={inputStep}
          value={value}
          placeholder={placeholder}
          disabled={disabled}
          aria-label={inputLabel}
          onChange={(event) => onChange(event.target.value)}
          onBlur={onCommit}
        />
        <button
          type="button"
          aria-label={`Sumar ${label.toLocaleLowerCase('es-ES')}`}
          disabled={disabled}
          onClick={() => onChange(stepValue(value, seed, step))}
        >
          +
        </button>
      </div>
    </div>
  );
}
