import { useEffect, useState, type FormEvent } from 'react';
import { ApiRequestError } from '../../api/client';
import { getProfile, updateDefaultObjectives, type DefaultObjectives } from '../../api/profile';
import { Button } from '../../components/Button';
import { Card } from '../../components/Card';
import { TextField } from '../../components/FormField';
import { SettingsRow } from './SettingsRow';

const INITIAL_OBJECTIVES: DefaultObjectives = {
  caloricDeficitKcal: 300,
  proteinTargetG: 140,
  dailyWaterMl: 2500,
};

/**
 * Default nutrition objectives (`GET /api/v1/profile`, `PATCH /api/v1/profile/objectives`).
 */
export function ObjectivesSection() {
  const [objectives, setObjectives] = useState<DefaultObjectives>(INITIAL_OBJECTIVES);
  const [editing, setEditing] = useState(false);
  const [deficit, setDeficit] = useState(String(INITIAL_OBJECTIVES.caloricDeficitKcal));
  const [protein, setProtein] = useState(String(INITIAL_OBJECTIVES.proteinTargetG));
  const [water, setWater] = useState(String(INITIAL_OBJECTIVES.dailyWaterMl));
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let active = true;
    getProfile()
      .then((profile) => {
        if (!active || !profile.defaultObjectives) return;
        setObjectives(profile.defaultObjectives);
        setDeficit(String(profile.defaultObjectives.caloricDeficitKcal));
        setProtein(String(profile.defaultObjectives.proteinTargetG));
        setWater(String(profile.defaultObjectives.dailyWaterMl));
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
        caloricDeficitKcal: Number(deficit),
        proteinTargetG: Number(protein),
        dailyWaterMl: Number(water),
      });
      if (updated.defaultObjectives) {
        setObjectives(updated.defaultObjectives);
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
        <form onSubmit={save} aria-busy={saving || undefined}>
          {error && <p role="alert">{error}</p>}
          <TextField
            id="obj-deficit"
            label="Déficit calórico diario (kcal)"
            type="number"
            min="0"
            required
            disabled={saving}
            value={deficit}
            onChange={(event) => setDeficit(event.target.value)}
          />
          <TextField
            id="obj-protein"
            label="Proteínas diarias (g)"
            type="number"
            min="0"
            required
            disabled={saving}
            value={protein}
            onChange={(event) => setProtein(event.target.value)}
          />
          <TextField
            id="obj-water"
            label="Agua diaria (ml)"
            type="number"
            min="0"
            required
            disabled={saving}
            value={water}
            onChange={(event) => setWater(event.target.value)}
          />
          <div>
            <Button
              type="button"
              variant="ghost"
              disabled={saving}
              onClick={() => {
                setDeficit(String(objectives.caloricDeficitKcal));
                setProtein(String(objectives.proteinTargetG));
                setWater(String(objectives.dailyWaterMl));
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
            value={`${objectives.caloricDeficitKcal} kcal`}
          />
          <SettingsRow label="Proteínas diarias" value={`${objectives.proteinTargetG} g`} />
          <SettingsRow label="Agua diaria" value={`${objectives.dailyWaterMl} ml`} />
          <Button type="button" variant="secondary" onClick={() => setEditing(true)}>
            Editar objetivos
          </Button>
        </>
      )}
    </Card>
  );
}
