import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { EmptyState } from '../components/EmptyState';
import { ErrorState } from '../components/ErrorState';
import { Icon } from '../components/Icon';
import { IconButton } from '../components/IconButton';
import { LoadingState } from '../components/LoadingState';
import { Modal } from '../components/Modal';
import { useNotify } from '../components/NotificationProvider';
import { TypedConfirmDialog } from '../components/TypedConfirmDialog';
import { ApiRequestError } from '../api/client';
import {
  activatePlan,
  changePlanStatus,
  deletePlan,
  getPlan,
  listPlans,
  type NutritionPlan,
  type PlanStatus,
} from '../api/plans';
import { PlanGenerationStatus } from './plan/PlanGenerationStatus';
import { PlanEditor } from './plan/PlanEditor';
import { PlanReview } from './plan/PlanReview';
import styles from './PlansPage.module.css';

/**
 * The user's nutrition plans (V53/V54).
 *
 * <p>Deliberately NOT a tab on the Administrar page, though every other editing
 * surface in the app lives there. That page says of itself "catálogos
 * compartidos por toda la aplicación", and a plan is the opposite: one
 * account's own diet, which the server scopes to the caller and shows to nobody
 * else. Putting it there would have been convenient and would have made the
 * page's own subtitle false.
 *
 * <p>Every macro figure on this screen is computed by the server against
 * today's food catalog. Nothing here recalculates and nothing here sends totals
 * back (ADR-006, ADR-001).
 */
const STATUS_LABELS: Record<PlanStatus, string> = {
  DRAFT: 'Borrador',
  ACTIVE: 'En curso',
  COMPLETED: 'Terminado',
  ARCHIVED: 'Archivado',
};

type State =
  | { readonly status: 'loading' }
  | { readonly status: 'error' }
  | { readonly status: 'ready'; readonly plans: NutritionPlan[] };

export function PlansPage() {
  const notify = useNotify();
  const [state, setState] = useState<State>({ status: 'loading' });
  const [editing, setEditing] = useState<NutritionPlan | undefined>(undefined);
  const [reviewing, setReviewing] = useState<NutritionPlan | undefined>(undefined);
  const [creating, setCreating] = useState(false);
  const [deleting, setDeleting] = useState<NutritionPlan | undefined>(undefined);
  const [actionError, setActionError] = useState<string | undefined>(undefined);

  const reload = useCallback(() => {
    setState({ status: 'loading' });
    listPlans()
      .then((plans) => setState({ status: 'ready', plans }))
      .catch(() => setState({ status: 'error' }));
  }, []);

  useEffect(reload, [reload]);

  const refreshedPlan = useRef<string | undefined>(undefined);
  const refreshGeneratedPlan = useCallback(
    (id: string) => {
      if (
        refreshedPlan.current !== id &&
        state.status === 'ready' &&
        !state.plans.some((plan) => plan.id === id)
      ) {
        refreshedPlan.current = id;
        reload();
      }
    },
    [state, reload],
  );

  const openPlan = async (id: string, preview = false) => {
    setActionError(undefined);
    try {
      // The list carries headers only, so the days are fetched when one is opened. A list that
      // resolved four twelve-week plans against the catalog would work out some three hundred
      // lines to render four names.
      const plan = await getPlan(id);
      if (preview || plan.generation.by === 'AI' || plan.days.some((day) => day.weekNumber > 1)) {
        setReviewing(plan);
      } else {
        setEditing(plan);
      }
    } catch {
      setActionError('No se pudo abrir el plan. Inténtalo de nuevo.');
    }
  };

  const act = async (what: () => Promise<unknown>, failure: string) => {
    setActionError(undefined);
    try {
      await what();
      reload();
    } catch (caught) {
      setActionError(caught instanceof ApiRequestError ? caught.message : failure);
    }
  };

  if (state.status === 'loading') {
    return <LoadingState message="Cargando planes…" />;
  }
  if (state.status === 'error') {
    return <ErrorState message="No se pudieron cargar los planes." onRetry={reload} />;
  }

  return (
    <div className={styles.wrapper}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>Mis planes</h1>
          <p className={styles.subtitle}>
            Qué comer cada día de la semana. Los macros salen del catálogo de alimentos, así que se
            mueven solos cuando corriges uno.
          </p>
        </div>
        <Button variant="accent" type="button" onClick={() => setCreating(true)}>
          + Plan
        </Button>
      </header>

      <Link className={styles.back} to="/app/nutrition">
        ← Volver a nutrición
      </Link>

      {actionError && (
        <p className={styles.error} role="alert">
          {actionError}
        </p>
      )}

      <PlanGenerationStatus
        plans={state.plans}
        onReady={refreshGeneratedPlan}
        onReview={(id) => void openPlan(id, true)}
      />

      {state.plans.length === 0 ? (
        <EmptyState
          title="Todavía no hay ningún plan"
          description="Un plan dice qué comer cada día. Mientras no haya ninguno en curso, la pantalla de nutrición no tiene nada que mostrar."
        />
      ) : (
        <ul className={styles.list}>
          {state.plans.map((plan) => (
            <li key={plan.id}>
              <Card>
                <div className={styles.row}>
                  <div className={styles.identity}>
                    <h2 className={styles.name}>{plan.name}</h2>
                    <div className={styles.meta}>
                      <Badge tone={plan.active ? 'accent' : 'neutral'}>
                        {STATUS_LABELS[plan.status]}
                      </Badge>
                      {plan.startDate && (
                        <span className={styles.dates}>desde {plan.startDate}</span>
                      )}
                    </div>
                    {plan.description && <p className={styles.description}>{plan.description}</p>}
                  </div>

                  <div className={`${styles.actions} ${styles.planActions}`}>
                    <Button type="button" variant="primary" onClick={() => openPlan(plan.id)}>
                      {plan.generation.by === 'AI' ? 'Revisar' : 'Editar'}
                    </Button>
                    {plan.status !== 'ARCHIVED' && (
                      <Button
                        type="button"
                        variant="secondary"
                        onClick={() =>
                          act(
                            () => changePlanStatus(plan.id, 'ARCHIVED'),
                            'No se pudo archivar el plan.',
                          )
                        }
                      >
                        Archivar
                      </Button>
                    )}
                    <IconButton
                      variant="surface"
                      tone="danger"
                      size="lg"
                      className={styles.deletePlan}
                      label={`Eliminar ${plan.name}`}
                      onClick={() => setDeleting(plan)}
                    >
                      <Icon name="trash" size={18} />
                    </IconButton>
                    {!plan.active && (
                      <Button
                        type="button"
                        variant="ghost"
                        onClick={() =>
                          act(
                            () =>
                              activatePlan(plan.id).then(() => notify.success('Plan en curso.')),
                            'No se pudo activar el plan.',
                          )
                        }
                      >
                        Seguir este
                      </Button>
                    )}
                  </div>
                </div>
              </Card>
            </li>
          ))}
        </ul>
      )}

      {(creating || editing) && (
        <Modal
          title={editing ? `Editar ${editing.name}` : 'Nuevo plan'}
          onClose={() => {
            setCreating(false);
            setEditing(undefined);
          }}
        >
          <PlanEditor
            plan={editing}
            onCancel={() => {
              setCreating(false);
              setEditing(undefined);
            }}
            onSaved={() => {
              setCreating(false);
              setEditing(undefined);
              reload();
            }}
          />
        </Modal>
      )}

      {reviewing && (
        <Modal title={`Revisar ${reviewing.name}`} onClose={() => setReviewing(undefined)}>
          <PlanReview
            plan={reviewing}
            onEdit={() => {
              const target = reviewing;
              setReviewing(undefined);
              setEditing(target);
            }}
            onActivate={async () => {
              await activatePlan(reviewing.id);
              setReviewing(undefined);
              notify.success('Plan en curso.');
              reload();
            }}
          />
        </Modal>
      )}

      {deleting && (
        <TypedConfirmDialog
          title={`Eliminar ${deleting.name}`}
          message="El plan y todos sus días desaparecen para siempre. Esta acción no se puede deshacer. Los alimentos y las recetas del catálogo no se tocan."
          confirmWord="eliminar"
          confirmLabel="Eliminar"
          onConfirm={() => {
            const target = deleting;
            setDeleting(undefined);
            act(() => deletePlan(target.id), 'No se pudo eliminar el plan.');
          }}
          onCancel={() => setDeleting(undefined)}
        />
      )}
    </div>
  );
}
