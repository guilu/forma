/**
 * Where an exercise's picture lives: one static file per catalog id under
 * `public/exercises/` (see the README there for where they come from and
 * their licence). Keyed by `exerciseId`, so the catalog stays the only list of
 * exercises — this is a lookup by name, not a second catalog.
 */
export function exerciseImageUrl(exerciseId: string): string {
  return `/exercises/${encodeURIComponent(exerciseId)}.webp`;
}
