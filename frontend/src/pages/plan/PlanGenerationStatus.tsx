import { useEffect, useState } from 'react';
import { ApiRequestError } from '../../api/client';
import {
  getLatestPlanGeneration,
  retryPlanGeneration,
  type PlanGenerationState,
} from '../../api/planRequests';
import type { NutritionPlan } from '../../api/plans';
import { Button } from '../../components/Button';
import { Card } from '../../components/Card';
import styles from '../PlansPage.module.css';

interface Props {
  readonly plans: readonly Pick<NutritionPlan, 'id' | 'status'>[];
  readonly onReady: (id: string) => void;
  readonly onReview: (id: string) => void;
}

export function PlanGenerationStatus({ plans, onReady, onReview }: Props) {
  const [request, setRequest] = useState<PlanGenerationState>();
  const [readError, setReadError] = useState(false);
  const [retryError, setRetryError] = useState(false);
  const [retrying, setRetrying] = useState(false);
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    async function read() {
      try {
        const next = await getLatestPlanGeneration();
        if (!active) return;
        setReadError(false);
        setRequest(next);
        if (next.status === 'PENDING' || next.status === 'GENERATING') {
          timer = setTimeout(read, 5000);
        }
        if (next.status === 'READY' && next.nutritionPlanId) {
          onReady(next.nutritionPlanId);
        }
      } catch (error) {
        if (!active) return;
        if (error instanceof ApiRequestError && error.status === 404) {
          setRequest(undefined);
        } else {
          setReadError(true);
        }
      }
    }
    void read();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [revision, onReady]);

  async function retry(id: string) {
    setRetryError(false);
    setRetrying(true);
    try {
      setRequest(await retryPlanGeneration(id));
      setRevision((value) => value + 1);
    } catch {
      setRetryError(true);
    } finally {
      setRetrying(false);
    }
  }

  if (readError) {
    return (
      <Card>
        <div className={styles.row}>
          <p role="alert">No se pudo consultar el estado de la solicitud.</p>
          <Button type="button" onClick={() => setRevision((value) => value + 1)}>
            Actualizar estado
          </Button>
        </div>
      </Card>
    );
  }
  if (!request || request.status === 'DELETED') return null;

  const planId = request.nutritionPlanId;
  const storedPlan = plans.find((plan) => plan.id === planId);
  if (storedPlan && storedPlan.status !== 'DRAFT') return null;
  return (
    <Card>
      <div className={styles.row}>
        <div className={styles.identity}>
          <h2 className={styles.name}>Solicitud de plan nutricional</h2>
          <p className={styles.description} role="status">
            {request.status === 'PENDING' && 'Solicitud guardada, pendiente de generación.'}
            {request.status === 'GENERATING' && 'Estamos preparando tu borrador.'}
            {request.status === 'FAILED' && 'No se pudo generar el borrador.'}
            {request.status === 'READY' && 'Tu borrador está listo para revisar.'}
          </p>
          {request.hasDrift && (
            <p className={styles.description}>
              Al generarlo, algunos totales calculados diferían de los objetivos declarados. Revisa
              las comidas y sus cantidades antes de seguir el plan.
            </p>
          )}
          {retryError && <p role="alert">No se pudo reintentar la solicitud.</p>}
        </div>
        {request.status === 'FAILED' && (
          <Button type="button" loading={retrying} onClick={() => void retry(request.id)}>
            Reintentar
          </Button>
        )}
        {request.status === 'READY' && planId && (
          <Button type="button" onClick={() => onReview(planId)}>
            Revisar borrador
          </Button>
        )}
      </div>
    </Card>
  );
}
