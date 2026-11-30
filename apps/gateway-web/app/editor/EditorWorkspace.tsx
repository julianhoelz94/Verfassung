'use client';

import { createContext, useContext, useEffect, useId, useState, type ReactNode } from 'react';
import { PanelLeft } from 'lucide-react';
import { useTranslation } from '../components/TranslationProvider';
import styles from './EditorWorkspace.module.css';

const NavigationContext = createContext<{ shown: boolean; id: string; toggle: () => void } | null>(null);

export function EditorNavigationToggle() {
  const navigation = useContext(NavigationContext), t = useTranslation();
  if (!navigation) return null;
  const label = t(navigation.shown ? { en: 'Hide article navigation', de: 'Artikelnavigation ausblenden' } : { en: 'Show article navigation', de: 'Artikelnavigation einblenden' });
  return <button type="button" className="btn btn-ghost btn-sm" aria-controls={navigation.id} aria-expanded={navigation.shown}
    aria-label={label} title={label} onClick={navigation.toggle}><PanelLeft size={18} aria-hidden="true" /></button>;
}

export function EditorNavigationProvider({ children }: { children: ReactNode }) {
  const [shown, setShown] = useState(false), id = useId();
  useEffect(() => {
    try {
      const value = localStorage.getItem('atlas-editor-navigation');
      if (value != null) queueMicrotask(() => setShown(value === 'shown'));
    } catch { /* The editor remains usable when browser storage is unavailable. */ }
  }, []);
  function toggleNavigation() {
    const next = !shown; setShown(next);
    try { localStorage.setItem('atlas-editor-navigation', next ? 'shown' : 'hidden'); } catch { /* View preference is optional. */ }
  }
  return <NavigationContext.Provider value={{ shown, id, toggle: toggleNavigation }}>{children}</NavigationContext.Provider>;
}

export function EditorWorkspace({ navigation, children }: { navigation: ReactNode; children: ReactNode }) {
  const controls = useContext(NavigationContext);
  if (!controls) throw new Error('EditorWorkspace requires EditorNavigationProvider');
  return <div className={styles.workspace} data-navigation={controls.shown ? 'shown' : 'hidden'}>
    <div id={controls.id} hidden={!controls.shown} className={styles.navigation}>{navigation}</div>
    <div className={styles.document}>{children}</div>
  </div>;
}
