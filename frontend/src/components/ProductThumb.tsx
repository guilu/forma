import { useState } from 'react';
import { Icon, type IconName } from './Icon';
import styles from './ProductThumb.module.css';

interface ProductThumbProps {
  readonly imageUrl?: string | null;
  readonly fallbackIcon?: IconName;
}

/**
 * Small square product thumbnail with automatic fallback to an icon when the
 * product has no image URL or fails to load.
 */
export function ProductThumb({ imageUrl, fallbackIcon = 'shopping' }: ProductThumbProps) {
  const [failed, setFailed] = useState(false);

  return (
    <span className={styles.thumbBox} aria-hidden="true">
      {imageUrl && !failed ? (
        <img
          src={imageUrl}
          alt=""
          className={styles.thumbImg}
          loading="lazy"
          onError={() => setFailed(true)}
        />
      ) : (
        <Icon name={fallbackIcon} size={16} />
      )}
    </span>
  );
}
