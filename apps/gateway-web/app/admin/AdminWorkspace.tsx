'use client';

import { useId, useState, type ReactNode } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useAdminSettingFocus } from './use-admin-setting-focus';
import { hasUnsavedAdminFields } from './admin-unsaved-fields';
import { Stack } from '../components/layout/Layout';
import { BookText, House, KeyRound, Settings2, ShieldCheck, UsersRound } from 'lucide-react';
import { adminSectionDetails, adminSections, type AdminSection } from '../../lib/admin-sections';
import { useTranslation } from '../components/TranslationProvider';
import { WorkCollectionFrame, WorkCollectionHeader, WorkCollectionMenu } from '../components/layout/WorkCollection';
import chrome from '../components/layout/PageChrome.module.css';
import styles from './AdminWorkspace.module.css';

const icons = { overview: House, users: UsersRound, tokens: KeyRound, settings: Settings2, legal: BookText, access: ShieldCheck };

export function AdminSectionIcon({ section }: { section: AdminSection }) {
  const Icon = icons[section];
  return <Icon size={16} aria-hidden="true" />;
}

export function AdminWorkspace({ section, action, userCount, children }: {
  section: AdminSection;
  action?: ReactNode;
  userCount?: number;
  children: ReactNode;
}) {
  const t = useTranslation();
  const router = useRouter();
  useAdminSettingFocus();
  const [dirty, setDirty] = useState(false);
  const [destination, setDestination] = useState<AdminSection | null>(null);
  const draftHintId = useId();
  function refreshDraftState() {
    const unsaved = hasUnsavedAdminFields();
    setDirty(unsaved);
    if (!unsaved) setDestination(null);
  }
  const current = adminSectionDetails[section];
  return (
    <WorkCollectionFrame
      template={section === 'settings' ? 'settings' : 'collection'}
      className={styles.workspace}
      onInputCapture={refreshDraftState} onChangeCapture={refreshDraftState}
      header={<WorkCollectionHeader title="Administration" intro={t(adminSectionDetails.overview.description)} />}
      renderMenu={() => (
        <WorkCollectionMenu as="nav" className={styles.menu} label={t({ de: 'Administrationsbereiche', en: 'Administration sections' })}
          onFocusCapture={refreshDraftState} onPointerDownCapture={refreshDraftState}>
          <div className={styles.links}>
            {adminSections.map(item => {
              const { href, label } = adminSectionDetails[item];
              return (
                <Link key={item} href={href} className={chrome.tool} aria-current={item === section ? 'page' : undefined}
                  target={dirty && item !== section ? '_blank' : undefined}
                  rel={dirty && item !== section ? 'noopener' : undefined}
                  aria-describedby={dirty && item !== section ? draftHintId : undefined}
                  onNavigate={event => {
                    // A restored or autofilled field may change without sending an input event.
                    if (hasUnsavedAdminFields()) {
                      event.preventDefault();
                      setDirty(true);
                      if (item !== section) setDestination(item);
                    }
                  }}>
                  <AdminSectionIcon section={item} />{t(label)}
                </Link>
              );
            })}
          </div>
          <label className={styles.selector}>
            <span className="visually-hidden">{t({ de: 'Administrationsbereich', en: 'Administration section' })}</span>
            <select value={destination ? adminSectionDetails[destination].href : current.href}
              aria-describedby={dirty ? draftHintId : undefined}
              onChange={event => {
                if (hasUnsavedAdminFields()) {
                  setDirty(true);
                  const selected = adminSections.find(item => adminSectionDetails[item].href === event.target.value);
                  setDestination(selected === section ? null : selected ?? null);
                } else {
                  router.push(event.target.value);
                }
              }}>
              {adminSections.map(item => <option key={item} value={adminSectionDetails[item].href}>{t(adminSectionDetails[item].label)}</option>)}
            </select>
          </label>
          {action && <div className={styles.action}>{action}</div>}
          {dirty && <div className={styles.draftNotice}>
            <span id={draftHintId}>{t({
              de: 'Andere Bereiche öffnen in einem neuen Tab. Ihre ungespeicherten Änderungen bleiben hier.',
              en: 'Other sections open in a new tab. Your unsaved changes stay here.',
            })}</span>
            {destination && <a href={adminSectionDetails[destination].href} target="_blank" rel="noopener"
              onClick={() => setDestination(null)}>
              {t(adminSectionDetails[destination].label)} · {t({ de: 'In neuem Tab öffnen', en: 'Open in new tab' })}
            </a>}
          </div>}
        </WorkCollectionMenu>
      )}
    >
      <header className={styles.sectionHeading}>
        <h2>{t(current.title ?? current.label)}</h2>
        {userCount !== undefined && <span className={styles.count}>{t({ de: 'Konten', en: 'Accounts' })} · {userCount}</span>}
        {section !== 'overview' && <p>{t(current.description)}</p>}
      </header>
      {section === 'legal' || section === 'access'
        ? <Stack gap="card" className={styles.reading}>{children}</Stack>
        : children}
    </WorkCollectionFrame>
  );
}
