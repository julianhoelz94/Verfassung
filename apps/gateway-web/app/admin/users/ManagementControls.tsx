'use client';

import { ArrowRight, X } from 'lucide-react';
import { useSearchParams } from 'next/navigation';
import { createContext, useActionState, useContext, useId, useLayoutEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ui } from '../../../lib/messages';
import type { TokenRevealState } from '../../account/actions';
import { T, useTranslation } from '../../components/TranslationProvider';
import { Stack } from '../../components/layout/Layout';
import collection from '../../components/layout/WorkCollection.module.css';
import { Alert, Button } from '../../components/ui';
import styles from './ManagementControls.module.css';

export function useListLocation(path: string) {
  const params = useSearchParams();
  const trigger = useRef<HTMLElement | null>(null);
  function href(changes: Record<string, string>) {
    const next = new URLSearchParams(params);
    next.delete('error');
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    return path + (next.size ? '?' + next.toString() : '');
  }
  function change(values: Record<string, string>) {
    window.history.replaceState(null, '', href(values));
  }
  function open(values: Record<string, string>, button: HTMLElement) {
    trigger.current = button;
    change(values);
  }
  return { params, href, change, open, trigger };
}

const RevealPending = createContext<(busy: boolean) => void>(() => {});

export function useRevealAction(action: (previous: TokenRevealState, form: FormData) => Promise<TokenRevealState>) {
  const setBusy = useContext(RevealPending);
  return useActionState(async (previous: TokenRevealState, form: FormData) => {
    try {
      return await action(previous, form);
    } finally {
      setBusy(false);
    }
  }, {});
}

export function ManagementDialog({ title, onClose, trigger, children }: {
  title: string; onClose: () => void; trigger: RefObject<HTMLElement | null>; children: ReactNode;
}) {
  const id = useId();
  const ref = useRef<HTMLDialogElement>(null);
  const t = useTranslation();
  const [busy, setBusy] = useState(false);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    const previous = trigger.current ?? document.activeElement;
    dialog.showModal();
    const target = document.getElementById(window.location.hash.slice(1));
    if (target && dialog.contains(target)) target.focus();
    return () => {
      dialog.close();
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, [trigger]);
  return <dialog className={styles.drawer} ref={ref} aria-labelledby={id}
    onCancel={event => { event.preventDefault(); if (!busy) onClose(); }}
    onSubmitCapture={event => {
      if (busy) {
        event.preventDefault();
      } else if (event.target instanceof HTMLFormElement && event.target.hasAttribute('data-credential-reveal')) {
        setBusy(true);
      }
    }}>
    <header className={styles.drawerHeader}><h2 id={id}>{title}</h2>
      <button type="button" className={styles.close} aria-label={t({ en: 'Close', de: 'Schließen' })} disabled={busy} onClick={onClose}>
        <X aria-hidden="true" size={20} />
      </button>
    </header>
    <RevealPending.Provider value={setBusy}>
      {/* Inert prevents competing commands without excluding controls from the submitted FormData. */}
      <div inert={busy} aria-busy={busy}><Stack className={styles.drawerBody}>{children}</Stack></div>
    </RevealPending.Provider>
  </dialog>;
}

export function ManageButton({ describedBy, onClick }: { describedBy: string; onClick: (button: HTMLButtonElement) => void }) {
  return <button type="button" aria-haspopup="dialog" aria-describedby={describedBy} className={collection.rowAction + ' ' + styles.rowButton} onClick={event => onClick(event.currentTarget)}>
    <span><T value={{ en: 'Manage', de: 'Verwalten' }} /></span><ArrowRight size={15} aria-hidden="true" />
  </button>;
}

export function ConfirmCommand({ action, label, confirmLabel, children }: {
  action: (data: FormData) => Promise<void>; label: string; confirmLabel: string; children: ReactNode;
}) {
  const [confirm, setConfirm] = useState(false);
  if (!confirm) return <Button type="button" onClick={() => setConfirm(true)}>{label}</Button>;
  return <form action={action} className={styles.confirm}>{children}<Button>{confirmLabel}</Button>
    <Button type="button" variant="ghost" onClick={() => setConfirm(false)}><T value={{ en: 'Cancel', de: 'Abbrechen' }} /></Button>
  </form>;
}

export function CommandError({ error }: { error: string | null }) {
  if (!error) return null;
  return <Alert tone="error"><T value={error === 'forbidden' ? ui.admin.users.page.administratorRoleRequired : ui.admin.users.page.thatAccountActionCouldNotBeCompleted} /></Alert>;
}
