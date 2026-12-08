import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { getProfile, updateDefaultObjectives } from '../../api/profile';
import { baseProfile } from '../../test/profileFixtures';
import { ObjectivesSection } from './ObjectivesSection';

vi.mock('../../api/profile', () => ({
  getProfile: vi.fn(),
  updateDefaultObjectives: vi.fn(),
}));

const getProfileMock = vi.mocked(getProfile);
const updateObjectivesMock = vi.mocked(updateDefaultObjectives);

describe('ObjectivesSection', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    getProfileMock.mockResolvedValue(
      baseProfile({
        defaultObjectives: {
          caloricDeficitKcal: 350,
          proteinTargetG: 155,
          dailyWaterMl: 2800,
        },
        firstRunCompleted: true,
      }),
    );
  });

  it('shows "Sin definir" when profile objectives are unset', async () => {
    getProfileMock.mockResolvedValue(
      baseProfile({
        defaultObjectives: {},
        firstRunCompleted: true,
      }),
    );

    render(<ObjectivesSection />);

    expect(await screen.findAllByText('Sin definir')).toHaveLength(3);
    expect(screen.queryByText(/undefined/)).not.toBeInTheDocument();
  });

  it('loads and displays default objectives and saves updates', async () => {
    updateObjectivesMock.mockResolvedValue(
      baseProfile({
        defaultObjectives: {
          caloricDeficitKcal: 350,
          proteinTargetG: 165,
          dailyWaterMl: 2800,
        },
        firstRunCompleted: true,
      }),
    );

    const user = userEvent.setup();
    render(<ObjectivesSection />);

    expect(
      screen.getByRole('heading', { name: 'Objetivos por defecto', level: 2 }),
    ).toBeInTheDocument();
    expect(await screen.findByText('350 kcal')).toBeInTheDocument();
    expect(screen.getByText('155 g')).toBeInTheDocument();
    expect(screen.getByText('2800 ml')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Editar objetivos' }));
    const proteinInput = screen.getByLabelText('Proteínas diarias (g)');
    await user.clear(proteinInput);
    await user.type(proteinInput, '165');
    await user.click(screen.getByRole('button', { name: 'Guardar objetivos' }));

    await waitFor(() =>
      expect(updateObjectivesMock).toHaveBeenCalledWith({
        caloricDeficitKcal: 350,
        proteinTargetG: 165,
        dailyWaterMl: 2800,
      }),
    );
    expect(await screen.findByText('165 g')).toBeInTheDocument();
  });
});
