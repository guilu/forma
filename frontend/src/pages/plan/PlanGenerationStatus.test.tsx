import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { getLatestPlanGeneration, retryPlanGeneration } from '../../api/planRequests';
import { PlanGenerationStatus } from './PlanGenerationStatus';

vi.mock('../../api/planRequests', () => ({
  getLatestPlanGeneration: vi.fn(),
  retryPlanGeneration: vi.fn(),
}));

const read = vi.mocked(getLatestPlanGeneration);
const retry = vi.mocked(retryPlanGeneration);
const failed = {
  id: 'failed-request',
  status: 'FAILED',
  nutritionPlanId: null,
  hasDrift: false,
} as const;
const pending = { ...failed, id: 'new-request', status: 'PENDING' } as const;

afterEach(() => {
  vi.resetAllMocks();
});

describe('PlanGenerationStatus', () => {
  it('shows the audit warning and opens the generated draft for review', async () => {
    read.mockResolvedValueOnce({
      ...pending,
      status: 'READY',
      nutritionPlanId: 'draft',
      hasDrift: true,
    });
    const onReady = vi.fn();
    const onReview = vi.fn();
    render(<PlanGenerationStatus plans={[]} onReady={onReady} onReview={onReview} />);

    const review = await screen.findByRole('button', { name: 'Revisar borrador' });
    expect(onReady).toHaveBeenCalledWith('draft');
    expect(screen.getByText(/diferían de los objetivos declarados/)).toBeInTheDocument();
    await userEvent.click(review);
    expect(onReview).toHaveBeenCalledWith('draft');
  });

  it('retries the failed request and watches the new one', async () => {
    read.mockResolvedValueOnce(failed).mockResolvedValue(pending);
    retry.mockResolvedValueOnce(pending);
    render(<PlanGenerationStatus plans={[]} onReady={vi.fn()} onReview={vi.fn()} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }));

    expect(retry).toHaveBeenCalledWith('failed-request');
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('pendiente'));
  });
});
