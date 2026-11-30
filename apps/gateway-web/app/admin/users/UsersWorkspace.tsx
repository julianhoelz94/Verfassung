'use client';

import { useState } from 'react';
import { Plus, UserRound } from 'lucide-react';
import type { AdminUser } from '../../../lib/identity-client';
import { ui } from '../../../lib/messages';
import { roleMessage, statusMessage } from '../../../lib/ui-labels';
import { disableUserAction, enableUserAction } from '../../account/actions';
import { T, useTranslation } from '../../components/TranslationProvider';
import { WorkCollectionGroup, WorkCollectionMeta, WorkCollectionRow, WorkCollectionSection } from '../../components/layout/WorkCollection';
import collection from '../../components/layout/WorkCollection.module.css';
import { Alert, Button } from '../../components/ui';
import { AdminWorkspace } from '../AdminWorkspace';
import { ListFilters } from './ListFilters';
import { CommandError, ConfirmCommand, ManageButton, ManagementDialog, useListLocation } from './ManagementControls';
import styles from './ManagementControls.module.css';
import { RoleEditor } from './RoleEditor';
import { InviteUserForm, IssueResetForm, emptyInvite } from './TokenForms';

const roles = ['viewer', 'editor', 'reviewer', 'publisher', 'admin'];
const statuses = ['active', 'invited', 'pending_confirmation', 'disabled'];

export function UsersWorkspace({ users }: { users: AdminUser[] | null }) {
  const t = useTranslation();
  const [inviteDraft, setInviteDraft] = useState(emptyInvite);
  const location = useListLocation('/admin/users');
  const { params } = location;
  const query = (params.get('q') ?? '').trim().toLowerCase();
  const role = params.get('role'), status = params.get('status');
  const visible = (users ?? []).filter(user => user.email.toLowerCase().includes(query)
    && (!role || user.roles.includes(role)) && (!status || user.status === status));
  const grouped = [...new Set([...statuses, ...visible.map(user => user.status)])]
    .map(status => ({ status, users: visible.filter(user => user.status === status) }))
    .filter(group => group.users.length);
  const selected = users?.find(user => user.id === params.get('manage'));
  const creating = params.get('create') === '1';
  const inviteLabel = t({ en: 'Invite person', de: 'Person einladen' });
  const returnTo = location.href({});
  const close = () => location.change({ manage: '', create: '' });
  const manage = (user: AdminUser, trigger: HTMLButtonElement) => location.open({ manage: user.id, create: '' }, trigger);

  return <AdminWorkspace section="users" userCount={users?.length} action={
    <Button type="button" variant="primary" onClick={event => location.open({ create: '1', manage: '' }, event.currentTarget)}><Plus size={16} aria-hidden="true" />{inviteLabel}</Button>
  }>
    {!selected && !creating && <CommandError error={params.get('error')} />}
    {users === null ? <Alert tone="error"><T value={ui.admin.users.page.theUserListCouldNotBeLoaded} /></Alert> : <>
      <ListFilters location={location} searchLabel={t({ en: 'Search users', de: 'Benutzer suchen' })} filters={[
        { field: 'status', label: t(ui.admin.users.page.status), options: statuses.map(value => ({ value, label: t(statusMessage(value)) })) },
        { field: 'role', label: t(ui.admin.users.page.role), options: roles.map(value => ({ value, label: t(roleMessage(value)) })) },
      ]} />
      <WorkCollectionMeta summary={visible.length + ' ' + t(ui.admin.users.page.of) + ' ' + users.length + ' ' + t(ui.admin.users.page.users)}
        grouping={t({ en: 'Grouped by account status', de: 'Nach Kontostatus gruppiert' })} />
      <div className={collection.groups}>{grouped.map(group => <WorkCollectionGroup key={group.status} title={t(statusMessage(group.status))}>
        <WorkCollectionSection density="compact">{group.users.map(user => <WorkCollectionRow key={user.id} data-account={user.id}
          icon={<UserRound size={17} aria-hidden="true" />} iconTone={group.status === 'invited' ? 'info' : 'accent'}
          title={<button id={'account-' + user.id} type="button" aria-haspopup="dialog" onClick={event => manage(user, event.currentTarget)}
            className={collection.rowTitle + ' ' + styles.identity}>{user.email}</button>}
          details={user.roles.map(role => t(roleMessage(role))).join(' · ')}
          status={null} actions={<ManageButton describedBy={'account-' + user.id} onClick={button => manage(user, button)} />} />)}
        </WorkCollectionSection>
      </WorkCollectionGroup>)}</div>
      {!visible.length && <p><T value={ui.admin.users.page.noUsersMatchTheseFilters} /></p>}
    </>}
    {creating ? <ManagementDialog trigger={location.trigger} title={inviteLabel} onClose={close}><InviteUserForm returnTo={returnTo} draft={inviteDraft} onDraft={setInviteDraft} /></ManagementDialog>
      : selected ? <ManagementDialog trigger={location.trigger} key={selected.id} title={t({ en: 'Manage account', de: 'Konto verwalten' })} onClose={close}>
        <strong>{selected.email}</strong><span>{t(statusMessage(selected.status))}</span>
        <CommandError error={params.get('error')} />
        <AccountControls user={selected} returnTo={returnTo} />
      </ManagementDialog> : null}
  </AdminWorkspace>;
}

function AccountControls({ user, returnTo }: { user: AdminUser; returnTo: string }) {
  const t = useTranslation();
  if (user.status === 'invited') return <p><T value={ui.admin.users.page.waitingForTheInviteToBeAccepted} /></p>;
  if (user.status === 'pending_confirmation') return <p><T value={ui.admin.users.page.waitingForEmailConfirmation} /></p>;
  const fields = <><input type="hidden" name="userId" value={user.id} /><input type="hidden" name="returnTo" value={returnTo} /></>;
  if (!user.enabled) return <form action={enableUserAction}>{fields}<Button variant="primary"><T value={ui.admin.users.page.activate} /></Button></form>;
  return <>
    <RoleEditor userId={user.id} roles={user.roles} returnTo={returnTo} />
    <IssueResetForm userId={user.id} returnTo={returnTo} />
    <ConfirmCommand action={disableUserAction} label={t(ui.admin.users.page.disable)}
      confirmLabel={t({ en: 'Confirm disable', de: 'Deaktivierung bestätigen' })}>{fields}</ConfirmCommand>
  </>;
}
