import { useEffect, useState, type FormEvent } from 'react';
import { ApiRequestError } from '../../api/client';
import { getProfile, updateDefaultObjectives, type DefaultObjectives } from '../../api/profile';
import { Button } from '../../components/Button';
import { Card } from '../../components/Card';
import { TextField } from '../../components/FormField';
import { SettingsRow } from './SettingsRow';
import styles from './ObjectivesSection.module.css';

const EMPTY_OBJECTIVES: DefaultObjectives = {};

function fieldValue(value: number | null | undefined): string {
  return value == null ? '' : String(value);
}

function displayValue(value: number | null | undefined, unit: string): string {
  return value == null ? 'Sin definir' : `${value} ${unit}`;
}

/**
 * Default nutrition objectives (`GET /api/v1/profile`, `PATCH /api/v1/profile/objectives`).
 */
export function ObjectivesSection() {
  const [objectives, setObjectives] = useState<DefaultObjectives>(EMPTY_OBJECTIVES);
  const [editing, setEditing] = useState(false);
  const [deficit, setDeficit] = useState('');
  const [protein, setProtein] = useState('');
  const [water, setWater] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let active = true;
    getProfile()
      .then((profile) => {
        if (!active || !profile.defaultObjectives) return;
        setObjectives(profile.defaultObjectives);
        setDeficit(fieldValue(profile.defaultObjectives.caloricDeficitKcal));
        setProtein(fieldValue(profile.defaultObjectives.proteinTargetG));
        setWater(fieldValue(profile.defaultObjectives.dailyWaterMl));
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  async function save(event: FormEvent) {
    event.preventDefault();
    if (saving) return;
    setSaving(true);
    setError(undefined);
    try {
      const updated = await updateDefaultObjectives({
        caloricDeficitKcal: deficit.trim() === '' ? undefined : Number(deficit),
        proteinTargetG: protein.trim() === '' ? undefined : Number(protein),
        dailyWaterMl: water.trim() === '' ? undefined : Number(water),
      });
      if (updated.defaultObjectives) {
        setObjectives(updated.defaultObjectives);
        setDeficit(fieldValue(updated.defaultObjectives.caloricDeficitKcal));
        setProtein(fieldValue(updated.defaultObjectives.proteinTargetG));
        setWater(fieldValue(updated.defaultObjectives.dailyWaterMl));
      }
      setEditing(false);
    } catch (caught) {
      setError(
        caught instanceof ApiRequestError
          ? caught.message
          : 'No se pudieron guardar los objetivos.',
      );
    } finally {
      setSaving(false);
    }
  }

  return (
    <Card title="Objetivos por defecto" headingLevel={2}>
      {editing ? (
        <form className={styles.form} onSubmit={save} aria-busy={saving || undefined}>
          {error && <p role="alert">{error}</p>}
          <TextField
            id="obj-deficit"
            label="Déficit calórico diario (kcal)"
            type="number"
            min="0"
            placeholder="Ej. 300 (0 si mantienes peso)"
            disabled={saving}
            value={deficit}
            onChange={(event) => setDeficit(event.target.value)}
          />
          <TextField
            id="obj-protein"
            label="Proteínas diarias (g)"
            type="number"
            min="0"
            placeholder="Ej. 140 (1,6-2,2 g/kg)"
            disabled={saving}
            value={protein}
            onChange={(event) => setProtein(event.target.value)}
          />
          <TextField
            id="obj-water"
            label="Agua diaria (ml)"
            type="number"
            min="0"
            placeholder="Ej. 2500 (~30-35 ml/kg)"
            disabled={saving}
            value={water}
            onChange={(event) => setWater(event.target.value)}
          />
          <p className={styles.hint}>
            Referencia orientativa: déficit 300-500 kcal para perder grasa (0 en mantenimiento),
            proteína 1,6-2,2 g/kg de peso y agua 2000-3000 ml según actividad.
          </p>
          <div className={styles.actions}>
            <Button
              type="button"
              variant="ghost"
              disabled={saving}
              onClick={() => {
                setDeficit(fieldValue(objectives.caloricDeficitKcal));
                setProtein(fieldValue(objectives.proteinTargetG));
                setWater(fieldValue(objectives.dailyWaterMl));
                setError(undefined);
                setEditing(false);
              }}
            >
              Cancelar
            </Button>
            <Button type="submit" loading={saving}>
              Guardar objetivos
            </Button>
          </div>
        </form>
      ) : (
        <>
          <SettingsRow
            label="Déficit calórico diario"
            value={displayValue(objectives.caloricDeficitKcal, 'kcal')}
          />
          <SettingsRow
            label="Proteínas diarias"
            value={displayValue(objectives.proteinTargetG, 'g')}
          />
          <SettingsRow label="Agua diaria" value={displayValue(objectives.dailyWaterMl, 'ml')} />
          <p className={styles.hint}>
            Sirven como respaldo para hidratación y planes que no fijen objetivos propios.
          </p>
          <div className={styles.actions}>
            <Button type="button" variant="secondary" onClick={() => setEditing(true)}>
              Editar objetivos
            </Button>
          </div>
        </>
      )}
    </Card>
  );
}
