'use client';

import { useEffect } from 'react';
import { usePathname } from 'next/navigation';
import { settingAtFragment } from '../../lib/admin-settings-search';
import { useHydrated } from '../../lib/use-hydrated';
import styles from './AdminSettingsSearch.module.css';

export function focusAdminSetting() {
  const setting = settingAtFragment(location.pathname, location.hash);
  if (!setting) return;
  const target = document.getElementById(setting.target);
  const section = document.getElementById('main-content');
  const field = target ?? section?.querySelector<HTMLElement>('[role="alert"]') ?? section;
  if (!field) return;
  for (let parent = field.parentElement; parent; parent = parent.parentElement) {
    if (parent instanceof HTMLDetailsElement) parent.open = true;
  }
  const focus = field.matches(':disabled') ? field.parentElement ?? field : field;
  if (focus.tabIndex < 0) focus.tabIndex = -1;
  focus.classList.add(styles.focused);
  focus.scrollIntoView?.({ block: 'center' });
  focus.focus({ preventScroll: true });
  focus.addEventListener('blur', () => focus.classList.remove(styles.focused), { once: true });
}

/** Handle bookmarked fields, route changes and browser Back after the form has hydrated. */
export function useAdminSettingFocus() {
  const pathname = usePathname();
  const hydrated = useHydrated();
  useEffect(() => {
    if (!hydrated) return;
    const frame = requestAnimationFrame(focusAdminSetting);
    window.addEventListener('hashchange', focusAdminSetting);
    return () => {
      cancelAnimationFrame(frame);
      window.removeEventListener('hashchange', focusAdminSetting);
    };
  }, [hydrated, pathname]);
}
