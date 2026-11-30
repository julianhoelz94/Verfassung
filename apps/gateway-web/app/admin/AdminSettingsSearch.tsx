'use client';

import { useEffect, useRef, useState, type KeyboardEvent, type MouseEvent } from 'react';
import { X } from 'lucide-react';
import { usePathname, useRouter } from 'next/navigation';
import { adminSettingPath, findAdminSettings, type AdminSetting } from '../../lib/admin-settings-search';
import { useLocale, useTranslation } from '../components/TranslationProvider';
import { focusAdminSetting } from './use-admin-setting-focus';
import { hasUnsavedAdminFields } from './admin-unsaved-fields';
import styles from './AdminSettingsSearch.module.css';

const label = { en: 'Search settings', de: 'Einstellungen suchen' };
const noMatches = { en: 'No matching settings', de: 'Keine passenden Einstellungen' };

function isPlainClick(event: MouseEvent<HTMLAnchorElement>) {
  return event.button === 0 && !event.metaKey && !event.ctrlKey && !event.altKey && !event.shiftKey;
}

export function AdminSettingsSearch({ id, inline = false }: { id: string; inline?: boolean }) {
  const locale = useLocale();
  const t = useTranslation();
  const router = useRouter();
  const pathname = usePathname();
  const [hasDraft, setHasDraft] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const results = findAdminSettings(query, locale);
  const expanded = open && Boolean(query.trim());
  const listId = id + '-results';
  const activeId = expanded && results[active] ? listId + '-' + active : undefined;

  useEffect(() => {
    if (!expanded) return;
    function dismiss(event: PointerEvent) {
      if (!form.current?.contains(event.target as Node)) setOpen(false);
    }
    function hideInactiveSearch() {
      if (!form.current?.getClientRects().length) setOpen(false);
    }
    document.addEventListener('pointerdown', dismiss);
    window.addEventListener('resize', hideInactiveSearch);
    return () => {
      document.removeEventListener('pointerdown', dismiss);
      window.removeEventListener('resize', hideInactiveSearch);
    };
  }, [expanded]);

  useEffect(() => {
    if (activeId) document.getElementById(activeId)?.scrollIntoView?.({ block: 'nearest' });
  }, [activeId]);

  function select(event: MouseEvent<HTMLAnchorElement>, item: AdminSetting) {
    if (!isPlainClick(event)) return;
    const path = adminSettingPath(item, pathname);
    const hash = '#' + item.target;
    if (path === pathname) {
      event.preventDefault();
      if (location.hash !== hash) history.pushState(null, '', hash);
      focusAdminSetting();
    } else if (!hasDraft) {
      event.preventDefault();
      router.push(path + hash, { scroll: false });
    }
    setQuery('');
    setOpen(false);
    setActive(-1);
  }

  function keyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing) return;
    if (event.key === 'Tab') setOpen(false);
    if (event.key === 'Escape' && expanded) {
      event.preventDefault();
      setOpen(false);
      setActive(-1);
    }
    if (results.length && (event.key === 'ArrowUp' || event.key === 'ArrowDown')) {
      event.preventDefault();
      setOpen(true);
      const previous = event.key === 'ArrowUp';
      setActive(index => previous && index < 0 ? results.length - 1 : (index + (previous ? -1 : 1) + results.length) % results.length);
    }
  }

  return <form ref={form} role="search" aria-label={t(label)} className={[styles.search, inline && 'search-inline'].filter(Boolean).join(' ')}
    onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false); }}
    onSubmit={event => {
      event.preventDefault();
      if (expanded && results.length) document.getElementById(listId + '-' + Math.max(active, 0))?.click();
    }}>
    <label htmlFor={id} className="visually-hidden">{t(label)}</label>
    <div className={styles.field}>
      <input ref={input} id={id} type="search" role="combobox" autoComplete="off" spellCheck={false} maxLength={120}
        placeholder={t(label)} aria-autocomplete="list" aria-controls={listId} aria-expanded={expanded}
        aria-activedescendant={activeId} value={query} onFocus={() => { setHasDraft(hasUnsavedAdminFields()); setOpen(true); }} onKeyDown={keyDown}
        onChange={event => { setQuery(event.target.value); setActive(-1); setOpen(true); }} />
      {query && <button type="button" className={styles.clear}
        aria-label={t({ en: 'Clear settings search', de: 'Einstellungssuche löschen' })}
        onClick={() => { setQuery(''); setActive(-1); input.current?.focus(); }}>
        <X size={16} aria-hidden="true" />
      </button>}
    </div>
    {!inline && <button type="submit" className="btn">{t({ en: 'Search', de: 'Suchen' })}</button>}
    <div className={styles.popup} hidden={!expanded}>
      <ul id={listId} role="listbox" aria-label={t({ en: 'Matching settings', de: 'Gefundene Einstellungen' })}>
        {results.map((item, index) => {
          const path = adminSettingPath(item, pathname);
          const separate = hasDraft && path !== pathname;
          return <li key={item.path + item.target} role="none">
            <a id={listId + '-' + index} href={(path === pathname ? '' : path) + '#' + item.target}
              role="option" tabIndex={-1} aria-selected={index === active}
              target={separate ? '_blank' : undefined} rel={separate ? 'noopener' : undefined}
              onMouseDown={event => { if (isPlainClick(event)) event.preventDefault(); }} onMouseMove={() => setActive(index)}
              onClick={event => select(event, item)}>
              <strong>{t(item.label)}</strong><small>{t(item.section)}</small>
              {separate && <small>{t({ en: 'Opens a new tab to keep your unsaved changes', de: 'Öffnet einen neuen Tab und erhält Ihre ungespeicherten Änderungen' })}</small>}
            </a>
          </li>;
        })}
        {!results.length && <li role="option" aria-disabled="true" aria-selected="false">{t(noMatches)}</li>}
      </ul>
    </div>
    <span role="status" className="visually-hidden">{expanded && (results.length
      ? t({ en: results.length + ' settings found', de: results.length + ' Einstellungen gefunden' })
      : t(noMatches))}</span>
  </form>;
}
