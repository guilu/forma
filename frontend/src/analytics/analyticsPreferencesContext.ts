import { createContext } from 'react';

export const AnalyticsPreferencesContext = createContext<(() => void) | null>(null);
