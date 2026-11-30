'use client';

import { useState } from 'react';
import { KeyRound, Plus } from 'lucide-react';
import { FormattedDate } from '../../../lib/format-date';
import type { ServiceToken } from '../../../lib/identity-client';
import { ui } from '../../../lib/messages';
import { revokeServiceTokenAction } from '../../account/actions';
import { T, useTranslation } from '../../components/TranslationProvider';
import { WorkCollectionGroup, WorkCollectionMeta, WorkCollectionRow, WorkCollectionSection } from '../../components/layout/WorkCollection';
import collection from '../../components/layout/WorkCollection.module.css';
import { Alert, Button } from '../../components/ui';
import { AdminWorkspace } from '../AdminWorkspace';
import { ListFilters } from '../users/ListFilters';
import { CommandError, ConfirmCommand, ManageButton, ManagementDialog, useListLocation } from '../users/ManagementControls';
import styles from '../users/ManagementControls.module.css';
import { CreateServiceTokenForm, RotateServiceTokenForm, emptyServiceToken } from '../users/TokenForms';

const states = ['active', 'expired', 'revoked'] as const;
const stateLabels = { active: ui.admin.users.page.active, expired: { en: 'Expired', de: 'Abgelaufen' }, revoked: ui.admin.users.page.revoked };

function tokenState(token: ServiceToken, now: number) {
  if (token.revokedAt) return 'revoked';
  return Date.parse(token.expiresAt) <= now ? 'expired' : 'active';
}

export function TokensWorkspace({ tokens, now }: { tokens: ServiceToken[] | null; now: number }) {
  const t = useTranslation();
  const [draft, setDraft] = useState(emptyServiceToken);
  const location = useListLocation('/admin/service-tokens');
  const { params } = location;
  const query = (params.get('q') ?? '').trim().toLowerCase();
  const status = params.get('status');
  const visible = (tokens ?? []).filter(token => (!status || tokenState(token, now) === status)
    && [token.name, ...token.scopes].some(value => value.toLowerCase().includes(query)));
  const selected = tokens?.find(token => token.id === params.get('manage'));
  const creating = params.get('create') === '1';
  const createLabel = t({ en: 'Create token', de: 'Token erstellen' });
  const close = () => location.change({ manage: '', create: '' });
  const manage = (token: ServiceToken, trigger: HTMLButtonElement) => location.open({ manage: token.id, create: '' }, trigger);
  return <AdminWorkspace section="tokens" action={
    <Button type="button" variant="primary" onClick={event => location.open({ create: '1', manage: '' }, event.currentTarget)}><Plus size={16} aria-hidden="true" />{createLabel}</Button>
  }>
    {!selected && !creating && <CommandError error={params.get('error')} />}
    {tokens === null ? <Alert tone="error"><T value={{ en: 'Service tokens could not be loaded.', de: 'Die Dienst-Tokens konnten nicht geladen werden.' }} />{' '}
      <a href={location.href({})}><T value={{ en: 'Try again', de: 'Erneut versuchen' }} /></a>
    </Alert> : <>
      <ListFilters location={location} searchLabel={t({ en: 'Search service tokens', de: 'Dienst-Tokens suchen' })}
        filters={[{ field: 'status', label: t(ui.admin.users.page.status), options: states.map(value => ({ value, label: t(stateLabels[value]) })) }]} />
      <WorkCollectionMeta summary={visible.length + ' ' + t(ui.admin.users.page.of) + ' ' + tokens.length + ' ' + t(ui.admin.users.page.serviceTokens)}
        grouping={t({ en: 'Grouped by access status', de: 'Nach Zugangsstatus gruppiert' })} />
      <div className={collection.groups}>{states.map(state => {
        const group = visible.filter(token => tokenState(token, now) === state);
        if (!group.length) return null;
        return <WorkCollectionGroup key={state} title={t(stateLabels[state])}><WorkCollectionSection>
          {group.map(token => <WorkCollectionRow key={token.id} data-token={token.id} icon={<KeyRound size={17} aria-hidden="true" />}
            title={<button id={'service-token-' + token.id} type="button" aria-haspopup="dialog" onClick={event => manage(token, event.currentTarget)}
              className={collection.rowTitle + ' ' + styles.identity}>{token.name}</button>}
            details={token.scopes.join(' · ')} status={<><T value={ui.remainingStatus.expires} /> <FormattedDate value={token.expiresAt} /></>}
            actions={<ManageButton describedBy={'service-token-' + token.id} onClick={button => manage(token, button)} />} />)}
        </WorkCollectionSection></WorkCollectionGroup>;
      })}</div>
      {!visible.length && <p><T value={{ en: 'No matching service tokens.', de: 'Keine passenden Dienst-Tokens.' }} /></p>}
    </>}
    <p className="muted"><T value={ui.admin.users.page.machineTokensExpireAfter90DaysUnless} /></p>
    {creating ? <ManagementDialog trigger={location.trigger} title={createLabel} onClose={close}><CreateServiceTokenForm returnTo={location.href({})} draft={draft} onDraft={setDraft} /></ManagementDialog>
      : selected ? <ManagementDialog trigger={location.trigger} key={selected.id} title={t({ en: 'Manage service token', de: 'Dienst-Token verwalten' })} onClose={close}>
        <strong>{selected.name}</strong><span>{selected.scopes.join(' · ')}</span>
        <span>{t(stateLabels[tokenState(selected, now)])} · <T value={ui.remainingStatus.expires} /> <FormattedDate value={selected.expiresAt} /></span>
        <CommandError error={params.get('error')} />
        {!selected.revokedAt && <>
          <RotateServiceTokenForm tokenId={selected.id} returnTo={location.href({})} />
          <ConfirmCommand action={revokeServiceTokenAction} label={t(ui.admin.users.page.revoke)}
            confirmLabel={t({ en: 'Confirm revocation', de: 'Widerruf bestätigen' })}>
            <input type="hidden" name="tokenId" value={selected.id} /><input type="hidden" name="returnTo" value={location.href({})} />
          </ConfirmCommand>
        </>}
      </ManagementDialog> : null}
  </AdminWorkspace>;
}
