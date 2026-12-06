import { useEffect, useRef } from 'react';
import { Button } from '../../components/Button';
import { ButtonLink } from '../../components/ButtonLink';
import { Icon } from '../../components/Icon';
import { measure } from '../../format/measures';
import styles from './PlanGenerator.module.css';

export function PlanReady({
  planKcal,
  onRestart,
}: {
  readonly planKcal: number;
  readonly onRestart: () => void;
}) {
  const titleRef = useRef<HTMLHeadingElement>(null);
  useEffect(() => titleRef.current?.focus(), []);

  return (
    <div className={styles.readyWrapper}>
      <div className={styles.ready}>
        <div className={styles.readyHead}>
          <span className={styles.readyIcon} aria-hidden="true">
            <Icon name="check" size={44} />
          </span>
          <h1 ref={titleRef} tabIndex={-1} className={styles.readyTitle}>
            Tu objetivo calórico estimado
          </h1>
          <p className={styles.headlineValue}>
            <span className={styles.headlineNumber}>{measure(planKcal)}</span>{' '}
            <span className={styles.headlineUnit}>kcal/día</span>
          </p>
          <p className={styles.readyLead}>
            Hemos guardado tu solicitud. Si quieres registrar comidas, entrenamientos y mediciones,
            puedes crear una cuenta gratuita en FORMA.
          </p>
        </div>

        <div className={styles.readyActions}>
          <Button type="button" variant="secondary" onClick={onRestart}>
            Volver a calcular
          </Button>
          <ButtonLink variant="accent" to="/register">
            Crear mi cuenta gratis
          </ButtonLink>
        </div>
      </div>

      <p className={styles.disclaimer}>
        La estimación es orientativa y no sustituye la valoración de un profesional de la salud.
      </p>
    </div>
  );
}
