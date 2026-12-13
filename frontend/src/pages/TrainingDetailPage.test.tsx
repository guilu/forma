import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  getMuscleMap,
  getSessionSets,
  getTrainingWeek,
  getWorkout,
  putSessionSet,
} from '../api/training';
import { getProfile } from '../api/profile';
import { TrainingDetailPage } from './TrainingDetailPage';

vi.mock('../api/training', () => ({
  getTrainingWeek: vi.fn(),
  getWorkout: vi.fn(),
  getMuscleMap: vi.fn(),
  getSessionSets: vi.fn(),
  putSessionSet: vi.fn(),
  updateSessionStatus: vi.fn(),
}));

vi.mock('../api/profile', () => ({ getProfile: vi.fn() }));

const weekMock = vi.mocked(getTrainingWeek);
const workoutMock = vi.mocked(getWorkout);
const muscleMapMock = vi.mocked(getMuscleMap);
const setsMock = vi.mocked(getSessionSets);
const putSetMock = vi.mocked(putSessionSet);

function renderPage() {
  render(
    <MemoryRouter initialEntries={['/app/training/SUNDAY%3ASTRENGTH']}>
      <Routes>
        <Route path="/app/training/:sessionId" element={<TrainingDetailPage />} />
      </Routes>
    </MemoryRouter>,
  );
}

/**
 * Same session as the default `weekMock`, but `PLANNED`: the set table locks every
 * row while its session is `COMPLETED` (a finished workout is not re-editable), so
 * tests that persist a set write need a session still in progress.
 */
function plannedWeekMock() {
  return {
    days: [
      {
        dayOfWeek: 'SUNDAY',
        rest: false,
        sessions: [
          {
            id: 'SUNDAY:STRENGTH',
            kind: 'STRENGTH' as const,
            bodyView: 'FRONT' as const,
            title: 'Fuerza · Pierna y core',
            detail: '5 ejercicios',
            status: 'PLANNED' as const,
            workoutType: 'LEGS',
          },
        ],
      },
    ],
  };
}

/** Opens an exercise's set dialog from its card and returns the dialog. */
async function openExercise(name: string): Promise<HTMLElement> {
  fireEvent.click(await screen.findByRole('button', { name: `Registrar series de ${name}` }));
  return screen.getByRole('dialog', { name });
}

function weightInput(dialog: HTMLElement, setNumber: number): HTMLElement {
  return within(dialog).getByRole('spinbutton', {
    name: `Peso, Sentadilla goblet, serie ${setNumber}`,
  });
}

function repsInput(dialog: HTMLElement, setNumber: number): HTMLElement {
  return within(dialog).getByRole('spinbutton', {
    name: `Repeticiones, Sentadilla goblet, serie ${setNumber}`,
  });
}

describe('TrainingDetailPage', () => {
  beforeEach(() => {
    weekMock.mockReset();
    workoutMock.mockReset();
    muscleMapMock.mockReset();
    setsMock.mockReset();
    putSetMock.mockReset();
    // A fresh week starts with an empty log (spec "La semana nueva arranca
    // limpia"); individual tests below override this to exercise hydration.
    setsMock.mockResolvedValue({ sessionId: 'SUNDAY:STRENGTH', sets: [] });
    putSetMock.mockResolvedValue({
      exerciseId: 'goblet-squat',
      setNumber: 1,
      weightKg: null,
      reps: null,
      done: false,
    });
    weekMock.mockResolvedValue({
      days: [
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
              status: 'COMPLETED',
              workoutType: 'LEGS',
            },
          ],
        },
      ],
    });
    workoutMock.mockResolvedValue({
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
          exerciseId: 'dead-bug',
          exerciseName: 'Dead bug',
          order: 2,
          sets: 3,
          repScheme: 'RANGE',
          repsMin: 10,
          repsMax: 15,
          restSeconds: 45,
          rir: 2,
        },
      ],
    });
    vi.mocked(getProfile).mockResolvedValue({ sex: 'MALE' } as never);
    muscleMapMock.mockResolvedValue({
      sessionId: 'SUNDAY:STRENGTH',
      muscles: [
        { muscle: 'cuádriceps', load: 'HIGH' },
        { muscle: 'glúteos', load: 'MEDIUM' },
        { muscle: 'core', load: 'LOW' },
      ],
    });
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('renders the selected real workout prescription as a list of exercise rows', async () => {
    renderPage();

    expect(
      await screen.findByRole('heading', { name: 'Pierna y core', level: 1 }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Volver a Entrenamiento/i })).toHaveAttribute(
      'href',
      '/app/training',
    );
    expect(workoutMock).toHaveBeenCalledWith('LEGS');
    expect(muscleMapMock).toHaveBeenCalledWith('SUNDAY:STRENGTH');

    const exercises = screen.getByRole('region', { name: 'Ejercicios del entrenamiento' });
    expect(
      within(exercises).getByRole('heading', { name: 'Sentadilla goblet' }),
    ).toBeInTheDocument();
    expect(within(exercises).getByRole('heading', { name: 'Dead bug' })).toBeInTheDocument();
    expect(
      within(exercises).getByText('4 series · 10–15 reps · RIR 2 · Desc 90 s'),
    ).toBeInTheDocument();
    expect(within(exercises).getByRole('img', { name: '0 de 4 series' })).toBeInTheDocument();
    // The sets are logged in a dialog now, not in a table per exercise.
    expect(within(exercises).queryAllByRole('spinbutton')).toHaveLength(0);
    expect(exercises.querySelector('img[src="/exercises/goblet-squat.webp"]')).not.toBeNull();
    // A completed session with nothing logged is 0 %, not 100 %: the ring counts
    // sets, and marking the session done does not invent the ones never logged.
    const progress = screen
      .getByRole('heading', { name: 'Progreso del entrenamiento' })
      .closest('section')!;
    expect(within(progress).getByText('0%')).toBeInTheDocument();

    // Named twice on purpose: once as a chip (the muscles this session leans
    // on) and once in the donut legend (every muscle it touches, with its share).
    const chart = screen.getByLabelText('Distribución relativa del enfoque muscular');
    expect(within(chart).getByText('Cuádriceps')).toBeInTheDocument();
    expect(screen.getAllByText('Cuádriceps')).toHaveLength(2);
  });

  it('draws both anatomy sheets with the session muscles lit, like the week card', async () => {
    vi.mocked(getProfile).mockResolvedValue({ sex: 'FEMALE' } as never);
    renderPage();
    await screen.findByRole('heading', { name: 'Pierna y core', level: 1 });

    const figures = await screen.findByRole('img', { name: /Cuádriceps/ });
    await waitFor(() =>
      expect(
        [...figures.querySelectorAll('[data-silhouette]')].map((element) =>
          element.getAttribute('data-silhouette'),
        ),
      ).toEqual(['female/front', 'female/back']),
    );
    const lit = [...figures.querySelectorAll('[data-muscle]')].map((element) =>
      element.getAttribute('data-muscle'),
    );
    expect(lit).toEqual(expect.arrayContaining(['QUADRICEPS', 'ABS', 'OBLIQUES']));
  });

  it('points at the first exercise with sets still open, only while the session is open', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    setsMock.mockResolvedValueOnce({
      sessionId: 'SUNDAY:STRENGTH',
      sets: [1, 2, 3, 4].map((setNumber) => ({
        exerciseId: 'goblet-squat',
        setNumber,
        weightKg: 20,
        reps: 10,
        done: true,
      })),
    });
    renderPage();
    await screen.findByRole('heading', { name: 'Pierna y core', level: 1 });

    const goblet = screen.getByRole('heading', { name: 'Sentadilla goblet' }).closest('li')!;
    const deadBug = screen.getByRole('heading', { name: 'Dead bug' }).closest('li')!;
    expect(deadBug).toHaveAttribute('data-current', 'true');
    expect(within(deadBug).getByText('Ahora')).toBeInTheDocument();
    expect(goblet).toHaveAttribute('data-current', 'false');
    expect(within(goblet).getByText('Completado')).toBeInTheDocument();
  });

  it('opens one exercise at a time and asks for its next set, in kilograms', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();

    const dialog = await openExercise('Sentadilla goblet');

    expect(within(dialog).getByRole('heading', { name: 'Serie 1 de 4' })).toBeInTheDocument();
    expect(within(dialog).getByText('Peso (kg)')).toBeInTheDocument();
    expect(
      within(dialog).getByRole('spinbutton', {
        name: 'Repeticiones, Sentadilla goblet, serie 1',
      }),
    ).toHaveValue(10);
    // Only the set on screen is editable: no other set's inputs are rendered.
    expect(within(dialog).getAllByRole('spinbutton')).toHaveLength(2);

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cerrar' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  /*
   * The legend is the only thing that says which donut slice is which, so a
   * row without its swatch is an unreadable chart. The colours themselves are
   * guarded at the token layer (styles/theme.test.ts).
   */
  it('gives every muscle-focus legend row a colour swatch matching its donut slice', async () => {
    renderPage();

    const chart = await screen.findByLabelText('Distribución relativa del enfoque muscular');
    const rows = within(chart).getAllByRole('listitem');

    expect(rows).toHaveLength(3);
    for (const row of rows) {
      expect(row.querySelector('[aria-hidden="true"]')).not.toBeNull();
    }
  });

  it('names the session metrics in Spanish, like the rest of the app', async () => {
    renderPage();

    const metrics = await screen.findByRole('region', { name: 'Métricas de la sesión' });

    expect(within(metrics).getByText('Tiempo transcurrido')).toBeInTheDocument();
    expect(within(metrics).getByText('Descanso')).toBeInTheDocument();
    expect(within(metrics).getByText('Volumen total')).toBeInTheDocument();
  });

  it('tracks elapsed time, logged set volume and the exercise’s rest countdown', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-08-11T08:00:00Z'));
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();

    const dialog = await openExercise('Sentadilla goblet');
    expect(screen.getByText('00:00')).toBeInTheDocument();
    expect(screen.getByText('0 kg')).toBeInTheDocument();

    fireEvent.change(weightInput(dialog, 1), { target: { value: '70' } });
    fireEvent.change(repsInput(dialog, 1), { target: { value: '10' } });
    fireEvent.click(within(dialog).getByRole('button', { name: /Completar serie 1/ }));

    expect(screen.getByText('700 kg')).toBeInTheDocument();
    expect(screen.getByText('90s')).toBeInTheDocument();
    expect(within(dialog).getByRole('status')).toHaveTextContent('1:30');
    expect(
      within(dialog).getByRole('button', { name: 'Reabrir Sentadilla goblet, serie 1' }),
    ).toHaveTextContent('1 · 70 kg × 10');
    expect(within(dialog).getByRole('heading', { name: 'Serie 2 de 4' })).toBeInTheDocument();

    act(() => {
      vi.advanceTimersByTime(1000);
    });
    expect(screen.getByText('00:01')).toBeInTheDocument();
    expect(screen.getByText('89s')).toBeInTheDocument();
  });

  /*
   * B.12 — the log persists server-side (training-set-log, design D6): the
   * page must show what the server already has, not an ephemeral in-memory
   * default that a reload would throw away.
   */
  it('hydrates the sets from the server on mount, not from an ephemeral default', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    setsMock.mockResolvedValueOnce({
      sessionId: 'SUNDAY:STRENGTH',
      sets: [{ exerciseId: 'goblet-squat', setNumber: 1, weightKg: 42.5, reps: 12, done: true }],
    });
    renderPage();

    const dialog = await openExercise('Sentadilla goblet');
    expect(setsMock).toHaveBeenCalledWith('SUNDAY:STRENGTH');
    expect(
      within(dialog).getByRole('button', { name: 'Reabrir Sentadilla goblet, serie 1' }),
    ).toHaveTextContent('1 · 42.5 kg × 12');
    // The next set starts from the weight just used.
    expect(weightInput(dialog, 2)).toHaveAttribute('placeholder', '42.5');
  });

  it('persists a set write when its weight or reps input loses focus (design D7)', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    fireEvent.change(weightInput(dialog, 1), { target: { value: '50' } });
    fireEvent.blur(weightInput(dialog, 1));

    await waitFor(() =>
      expect(putSetMock).toHaveBeenCalledWith('SUNDAY:STRENGTH', 'goblet-squat', 1, {
        weightKg: 50,
        reps: 10,
        done: false,
      }),
    );
  });

  it('persists a set write immediately when it is completed', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    fireEvent.change(weightInput(dialog, 1), { target: { value: '60' } });
    fireEvent.click(within(dialog).getByRole('button', { name: /Completar serie 1/ }));

    await waitFor(() =>
      expect(putSetMock).toHaveBeenCalledWith('SUNDAY:STRENGTH', 'goblet-squat', 1, {
        weightKg: 60,
        reps: 10,
        done: true,
      }),
    );
  });

  it('carries the last weight into the next set and steps it in 2.5 kg', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    fireEvent.change(weightInput(dialog, 1), { target: { value: '60' } });
    fireEvent.click(within(dialog).getByRole('button', { name: /Completar serie 1/ }));
    // Set 2 is logged without typing: the carried-over weight is what gets saved.
    fireEvent.click(within(dialog).getByRole('button', { name: /Completar serie 2/ }));
    await waitFor(() =>
      expect(putSetMock).toHaveBeenCalledWith('SUNDAY:STRENGTH', 'goblet-squat', 2, {
        weightKg: 60,
        reps: 10,
        done: true,
      }),
    );

    fireEvent.click(within(dialog).getByRole('button', { name: 'Sumar peso (kg)' }));
    expect(weightInput(dialog, 3)).toHaveValue(62.5);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Restar repeticiones' }));
    expect(repsInput(dialog, 3)).toHaveValue(9);
  });

  it('offers the next exercise once every set of this one is done', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    for (const setNumber of [1, 2, 3, 4]) {
      fireEvent.click(
        within(dialog).getByRole('button', { name: new RegExp(`Completar serie ${setNumber}`) }),
      );
    }
    expect(within(dialog).getByText('Ejercicio completado')).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: /Siguiente: Dead bug/ }));
    expect(screen.getByRole('dialog', { name: 'Dead bug' })).toBeInTheDocument();
  });

  it('locks the steppers of a session that is already completed', async () => {
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    expect(weightInput(dialog, 1)).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: /Completar serie 1/ })).toBeDisabled();
  });

  describe('progress ring', () => {
    function progressCard() {
      return screen
        .getByRole('heading', { name: 'Progreso del entrenamiento' })
        .closest('section')!;
    }

    it('counts done sets over the sets the template prescribes', async () => {
      weekMock.mockResolvedValueOnce(plannedWeekMock());
      setsMock.mockResolvedValueOnce({
        sessionId: 'SUNDAY:STRENGTH',
        sets: [
          { exerciseId: 'goblet-squat', setNumber: 1, weightKg: 20, reps: 15, done: true },
          { exerciseId: 'goblet-squat', setNumber: 2, weightKg: 22, reps: 12, done: true },
          { exerciseId: 'goblet-squat', setNumber: 3, weightKg: 22, reps: null, done: false },
        ],
      });
      renderPage();
      await screen.findByRole('heading', { name: 'Pierna y core', level: 1 });

      const card = progressCard();
      expect(within(card).getByText('29%')).toBeInTheDocument();
      expect(within(card).getByText('2 de 7 series')).toBeInTheDocument();
      expect(screen.getByRole('img', { name: '2 de 4 series' })).toBeInTheDocument();
    });

    it('shows the real share, not 100 %, for a completed session with sets still pending', async () => {
      setsMock.mockResolvedValueOnce({
        sessionId: 'SUNDAY:STRENGTH',
        sets: [{ exerciseId: 'dead-bug', setNumber: 1, weightKg: null, reps: 12, done: true }],
      });
      renderPage();
      await screen.findByRole('heading', { name: 'Pierna y core', level: 1 });

      const card = progressCard();
      expect(within(card).getByText('14%')).toBeInTheDocument();
      expect(within(card).getByText('1 de 7 series')).toBeInTheDocument();
      expect(within(card).getByText('¡Entrenamiento completado!')).toBeInTheDocument();
    });

    it('updates live when a set is completed and reopened, without reloading', async () => {
      weekMock.mockResolvedValueOnce(plannedWeekMock());
      renderPage();
      const dialog = await openExercise('Sentadilla goblet');
      const card = progressCard();
      expect(within(card).getByText('0 de 7 series')).toBeInTheDocument();

      fireEvent.click(within(dialog).getByRole('button', { name: /Completar serie 1/ }));
      expect(within(card).getByText('14%')).toBeInTheDocument();
      expect(within(card).getByText('1 de 7 series')).toBeInTheDocument();

      fireEvent.click(
        within(dialog).getByRole('button', { name: 'Reabrir Sentadilla goblet, serie 1' }),
      );
      expect(within(card).getByText('0%')).toBeInTheDocument();
      expect(within(card).getByText('0 de 7 series')).toBeInTheDocument();
      expect(within(dialog).getByRole('heading', { name: 'Serie 1 de 4' })).toBeInTheDocument();
      await waitFor(() => expect(putSetMock).toHaveBeenCalledTimes(2));
    });

    it('does not count orphaned sets outside the current template (design D6)', async () => {
      weekMock.mockResolvedValueOnce(plannedWeekMock());
      setsMock.mockResolvedValueOnce({
        sessionId: 'SUNDAY:STRENGTH',
        sets: [
          { exerciseId: 'removed-exercise', setNumber: 1, weightKg: 30, reps: 10, done: true },
          { exerciseId: 'goblet-squat', setNumber: 9, weightKg: 30, reps: 10, done: true },
        ],
      });
      renderPage();
      await screen.findByRole('heading', { name: 'Pierna y core', level: 1 });

      const card = progressCard();
      expect(within(card).getByText('0%')).toBeInTheDocument();
      expect(within(card).getByText('0 de 7 series')).toBeInTheDocument();
    });
  });

  it('shows a visible error when a set write fails', async () => {
    weekMock.mockResolvedValueOnce(plannedWeekMock());
    putSetMock.mockRejectedValueOnce(new Error('network down'));
    renderPage();
    const dialog = await openExercise('Sentadilla goblet');

    fireEvent.change(weightInput(dialog, 1), { target: { value: '55' } });
    fireEvent.blur(weightInput(dialog, 1));

    expect(await screen.findByRole('alert')).toHaveTextContent(/no se pudo guardar/i);
  });
});
