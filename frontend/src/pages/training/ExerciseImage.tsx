import { useState } from 'react';
import { Icon } from '../../components/Icon';
import { exerciseImageUrl } from './exerciseImageUrl';
import styles from './ExerciseImage.module.css';

/**
 * The exercise's picture, or the training icon when there is none. An exercise
 * added to the catalog before its picture is not an error, so a missing file
 * falls back quietly instead of showing a broken image.
 *
 * <p>Decorative: the exercise's name always sits next to it, so it carries an
 * empty `alt`.
 */
export function ExerciseImage({
  exerciseId,
  className,
}: {
  readonly exerciseId: string;
  readonly className?: string;
}) {
  const [failed, setFailed] = useState(false);
  const classes = [styles.frame, className].filter(Boolean).join(' ');

  if (failed) {
    return (
      <span className={classes} data-fallback="true">
        <Icon name="training" size={32} />
      </span>
    );
  }
  return (
    <span className={classes}>
      <img
        src={exerciseImageUrl(exerciseId)}
        alt=""
        loading="lazy"
        onError={() => setFailed(true)}
      />
    </span>
  );
}
