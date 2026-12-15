/**
 * Minimal inline-SVG icon set for the shell (FOR-81). Stroke-based line icons
 * keep the "technical dashboard" tone from docs/ui-guidelines.md without pulling
 * an icon dependency into the skeleton. Icons inherit `currentColor`.
 */

export type IconName =
  | 'dashboard'
  | 'measurements'
  | 'training'
  | 'nutrition'
  | 'shopping'
  | 'progress'
  | 'goals'
  | 'settings'
  | 'bell'
  | 'menu'
  | 'more'
  | 'user'
  | 'heart'
  | 'edit'
  | 'activity'
  | 'calendar'
  | 'clock'
  | 'cross'
  | 'close'
  | 'plus'
  | 'chevron'
  | 'search'
  | 'image'
  | 'inbox'
  | 'alertTriangle'
  | 'lock'
  | 'sun'
  | 'moon'
  | 'check'
  | 'externalLink'
  | 'trash'
  | 'refresh'
  | 'upload'
  | 'checkCircle'
  | 'play'
  | 'skip'
  | 'flag'
  | 'arrowRight'
  | 'share'
  | 'globe'
  | 'logout'
  | 'male'
  | 'female'
  | 'trendDown'
  | 'balance'
  | 'leaf'
  | 'coffee';

const PATHS: Record<IconName, string> = {
  dashboard: 'M3 3h7v7H3zM14 3h7v4h-7zM14 10h7v11h-7zM3 13h7v8H3z',
  /*
   * Mars and Venus, for the sex question in the public plan generator (FOR-190).
   * The funnel used the 🧔/👩 emoji, which is the one place in the app that did
   * — everything else draws from this set — and an emoji cannot take
   * `currentColor`, so a selected card could not tint its own glyph.
   */
  male: 'M10 19a5 5 0 1 0 0-10 5 5 0 0 0 0 10M13.6 10.4L20 4M15 4h5v5',
  female: 'M12 3a5 5 0 1 0 0 10 5 5 0 0 0 0-10M12 13v8M9 18h6',
  /* The mirror of `progress` (a rising line): a falling one, for a weight-loss
     objective. Same axes, so the pair reads as one family. */
  trendDown: 'M4 20V4M4 20h16M8 8l4 5 3-3 5 7',
  /* Arrows both ways off one axis — "hold where you are", for a maintenance
     objective. Not a literal scale: at 24px a scale's pans turn to mush. */
  balance: 'M3 12h18M7 8l-4 4 4 4M17 8l4 4-4 4',
  /* An olive leaf, for the Mediterranean eating style (the funnel had 🫒). */
  leaf: 'M4 20c0-8 6-14 16-16 0 10-6 16-16 16zM4 20c4-6 8-8 12-9',
  /* A cup with steam, for the landing footer's Buy Me a Coffee link. The steam
     is what tells it apart from `nutrition` at 14px, where a plain mug and a
     plain apple are the same rounded blob. */
  coffee: 'M18 8h1a3 3 0 0 1 0 6h-1M3 8h15v7a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4zM7 2v3M11 2v3M15 2v3',
  measurements: 'M3 12h4l3 7 4-14 3 7h4',
  training: 'M6 6v12M18 6v12M4 9h2v6H4zM18 9h2v6h-2zM6 12h12',
  /* An apple with a leaf. The earlier one — a round outline with a straight
     stem down its middle — read as a stopwatch in the sidebar; the dip at the
     top and the leaf are what make it fruit at 18px. */
  nutrition:
    'M12 7c-2-1.5-6-1.5-7.5 1.5S4 16 7 19c1.5 1.5 3 1.5 5 .5 2 1 3.5 1 5-.5 3-3 4-8 2.5-11S14 5.5 12 7zM12 7c0-2 1-3.5 3-4',
  shopping:
    'M4 4h2l2 12h10l2-8H7M9 20a1 1 0 1 0 0-2 1 1 0 0 0 0 2zM17 20a1 1 0 1 0 0-2 1 1 0 0 0 0 2z',
  progress: 'M4 20V4M4 20h16M8 16l4-5 3 3 5-7',
  goals: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM12 3v3M12 18v3',
  settings:
    'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19 12a7 7 0 0 0-.1-1l2-1.6-2-3.4-2.4 1a7 7 0 0 0-1.7-1l-.3-2.5H10l-.3 2.5a7 7 0 0 0-1.7 1l-2.4-1-2 3.4 2 1.6a7 7 0 0 0 0 2l-2 1.6 2 3.4 2.4-1a7 7 0 0 0 1.7 1l.3 2.5h3.4l.3-2.5a7 7 0 0 0 1.7-1l2.4 1 2-3.4-2-1.6a7 7 0 0 0 .1-1z',
  bell: 'M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0',
  menu: 'M4 6h16M4 12h16M4 18h16',
  more: 'M5 12h.01M12 12h.01M19 12h.01',
  user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM5 20a7 7 0 0 1 14 0',
  heart: 'M12 20s-7-4.35-9.5-8A5 5 0 0 1 12 6a5 5 0 0 1 9.5 6c-2.5 3.65-9.5 8-9.5 8z',
  edit: 'M12 20h9M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z',
  // Generic activity/heartbeat line — used for fitness-tracking providers
  // (e.g. Google Fit, FOR-57). Not a brand logo.
  activity: 'M3 12h4l2 5 4-14 2 9 2-5h4',
  calendar: 'M6 3v3M18 3v3M4 8h16M5 5h14a1 1 0 0 1 1 1v14H4V6a1 1 0 0 1 1-1z',
  // Dial + hands — durations and rest countdowns (training detail), where the
  // generic `activity` heartbeat read as "effort" rather than "time".
  clock: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2',
  // Generic medical cross — used for health-data providers (e.g. Apple
  // Health, FOR-57). Not a brand logo.
  cross: 'M12 4v16M4 12h16',
  // The dismiss X. Distinct from `cross` above, which is the medical symbol
  // (a plus) and was standing in for this — a "+" on a close button reads as
  // "add", the opposite of what the control does.
  close: 'M6 6l12 12M18 6L6 18',
  // Plain "+" for add actions (the shopping list's mobile summary sheet). Same
  // shape as `cross`, kept apart so each name says what it means.
  plus: 'M12 5v14M5 12h14',
  // Right-pointing chevron — decorative affordance for navigable/entry-point
  // rows (e.g. Ajustes, FOR-58).
  chevron: 'M9 6l6 6-6 6',
  search: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5',
  image: 'M4 5h16v14H4zM4 16l4.5-4.5 3 3L15 11l5 5M9 9h.01',
  // Empty tray — shared empty-state component (FOR-60).
  inbox: 'M3 12l2-7h14l2 7M3 12v6a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1v-6M3 12h5l1 2h6l1-2h5',
  // Warning triangle — shared recoverable-error-state component (FOR-60).
  alertTriangle: 'M12 4l9 16H3zM12 10v4M12 16.5v.01',
  // Padlock — shared permission/access-error-state component (FOR-60).
  lock: 'M6 11V8a6 6 0 0 1 12 0v3M5 11h14v9H5zM12 15v2',
  // Sun — switch to / indicate light theme (topbar theme toggle, FOR-62).
  sun: 'M12 4V2M12 22v-2M4 12H2M22 12h-2M5.6 5.6L4.2 4.2M19.8 19.8l-1.4-1.4M18.4 5.6l1.4-1.4M4.2 19.8l1.4-1.4M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z',
  // Crescent moon — switch to / indicate dark theme (topbar theme toggle, FOR-62).
  moon: 'M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z',
  // Checkmark — success feedback (notification toasts, FOR-63).
  check: 'M4 12l5 5 11-11',
  // External-link box + outward arrow — provider link-out/add-to-cart entry
  // point (shopping list item rows, FOR-118).
  externalLink: 'M14 4h6v6M20 4l-9 9M18 13v5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h5',
  // Trash can — destructive delete affordance (progress photo gallery, FOR-144).
  trash: 'M4 7h16M9 7V4h6v3M10 11v6M14 11v6M6 7l1 13h10l1-13',
  // Two arcs with arrowheads — the conventional "sync / do it again" mark.
  refresh: 'M20 12a8 8 0 0 1-13.7 5.7M4 12a8 8 0 0 1 13.7-5.7M4 18v-4h4M20 6v4h-4',
  // Upward arrow into a tray — upload affordance (progress photo upload, FOR-144).
  upload: 'M12 15V4M8 8l4-4 4 4M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3',
  // Circled checkmark — capability bullet on the public landing (FOR-185),
  // standing in for the template's `check_circle` Material symbol.
  checkCircle: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 12l3 3 5-6',
  // Start: the training screen's own action, and the shape everyone reads as
  // "begin". Drawn closed so the round join gives it the same soft corners the
  // rest of the set has.
  play: 'M8 5l11 7-11 7z',
  // Skip ahead — the same triangle against a bar, as on any transport control.
  skip: 'M6 5l9 7-9 7zM18 5v14',
  // The finish line: what completing a run is. A pennant rather than a
  // chequered flag, which at 17px would be a grey smudge.
  flag: 'M6 21V4M6 5h12l-2.5 3.5L18 12H6',
  // Rightward arrow — inline "read more" affordance (FOR-185 landing),
  // template symbol `arrow_forward`.
  arrowRight: 'M4 12h15M13 6l6 6-6 6',
  // Share node graph — footer social affordance (FOR-185 landing), template
  // symbol `share`.
  share:
    'M18 8a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM6 14.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM18 21a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM8.2 13.2l7.6 4M15.8 7.8l-7.6 4',
  // Globe — footer locale/site affordance (FOR-185 landing), template symbol
  // `language`.
  globe:
    'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c2.5 2.5 3.5 5.6 3.5 9s-1 6.5-3.5 9c-2.5-2.5-3.5-5.6-3.5-9s1-6.5 3.5-9z',
  // Arrow leaving an open-sided frame — the sign-out action in the topbar's
  // account menu (FOR-185).
  logout: 'M9 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h3M16 17l5-5-5-5M21 12H9',
};

interface IconProps {
  readonly name: IconName;
  readonly size?: number;
  readonly className?: string;
}

export function Icon({ name, size = 20, className }: IconProps) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.75}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      // Exposes which icon rendered for tests (e.g. IntegrationsSection's
      // FOR-116 fallback-consistency regression guard) without affecting
      // layout/paint. Icons are decorative (aria-hidden); this is not an
      // accessibility attribute.
      data-icon={name}
    >
      <path d={PATHS[name]} />
    </svg>
  );
}
