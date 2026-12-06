import { useContext } from 'react';
import { Button } from '../components/Button';
import { AnalyticsPreferencesContext } from './analyticsPreferencesContext';

export function AnalyticsPreferencesButton() {
  const openPreferences = useContext(AnalyticsPreferencesContext);
  if (!openPreferences) return null;

  return (
    <Button type="button" variant="secondary" onClick={openPreferences}>
      Configurar analítica
    </Button>
  );
}
