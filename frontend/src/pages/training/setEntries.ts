/**
 * The session page's local editing state for one set: the raw strings the
 * inputs hold, plus whether the set is ticked. Shared by the page, which owns
 * and persists it, and the per-exercise set dialog, which edits it.
 */
export type SetEntry = {
  readonly weight: string;
  readonly reps: string;
  readonly done: boolean;
};

export type SetEntries = Readonly<Record<string, SetEntry>>;

export function setKey(exerciseId: string, setNumber: number): string {
  return `${exerciseId}:${setNumber}`;
}

/** The weight a set's stepper starts from: its own, else the last one typed before it. */
export function previousWeight(entries: SetEntries, exerciseId: string, setNumber: number): string {
  for (let number = setNumber - 1; number >= 1; number -= 1) {
    const weight = entries[setKey(exerciseId, number)]?.weight;
    if (weight) return weight;
  }
  return '';
}
