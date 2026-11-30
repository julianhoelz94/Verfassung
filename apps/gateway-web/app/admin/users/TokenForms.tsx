'use client';

import type { ChangeEvent } from 'react';
import { T } from '../../components/TranslationProvider';
import { ui } from '../../../lib/messages';
import { useRevealAction } from './ManagementControls';
import { Alert, Button, Input } from '../../components/ui';
import { inviteUserAction, issueResetAction, createServiceTokenAction, rotateServiceTokenAction, type TokenRevealState } from '../../account/actions';
import { Stack } from '../../components/layout/Layout';
import { RoleFields } from './RoleFields';

export type InviteDraft = { email: string; roles: string[] };
export const emptyInvite = { email: '', roles: ['viewer'] };

export function InviteUserForm({ draft = emptyInvite, onDraft, returnTo = '/admin/users' }: {
  draft?: InviteDraft; onDraft?: (draft: InviteDraft) => void; returnTo?: string;
}) {
  const [state, action, pending] = useRevealAction(async (previous: TokenRevealState, data: FormData) => {
    const result = await inviteUserAction(previous, data);
    if (result.token) onDraft?.(emptyInvite);
    return result;
  });
  return (
    <>
      {state.token ? (
        <Alert tone="success">
          <T value={ui.admin.users.tokenforms.inviteCreatedIfOutboundMailIsConfigured} />{' '}
          <code>{state.token}</code>
        </Alert>
      ) : null}
      {state.error ? <Alert tone="error"><T value={ui.admin.users.tokenforms.thatAccountActionCouldNotBeCompleted} /></Alert> : null}
      {!state.token && <Stack as="form" data-credential-reveal action={action} onChange={(event: ChangeEvent<HTMLFormElement>) => {
        const data = new FormData(event.currentTarget);
        onDraft?.({ email: String(data.get('email') ?? ''), roles: data.getAll('role').map(String) });
      }}>
        <input type="hidden" name="returnTo" value={returnTo} />
        <Input label={<T value={ui.attrs.adminUsersTokenformsInputLabelEmail} />} id="email" name="email" type="email" defaultValue={draft.email} required />
        <RoleFields roles={draft.roles} />
        <Button variant="primary" disabled={pending}><T value={ui.admin.users.tokenforms.sendInvite} /></Button>
      </Stack>}
    </>
  );
}

export function IssueResetForm({ userId, returnTo }: { userId: string; returnTo: string }) {
  const [state, action] = useRevealAction(issueResetAction);
  return (
    <>
      {state.token ? (
        <Alert tone="success">
          <T value={ui.admin.users.tokenforms.resetTokenIssuedIfOutboundMailIs} />{' '}
          <code>{state.token}</code>
        </Alert>
      ) : null}
      {state.error ? <Alert tone="error"><T value={ui.admin.users.tokenforms.thatAccountActionCouldNotBeCompleted} /></Alert> : null}
      <Stack as="form" data-credential-reveal action={action}>
        <input type="hidden" name="userId" value={userId} />
        <input type="hidden" name="returnTo" value={returnTo} />
        <Button><T value={ui.admin.users.tokenforms.issueResetToken} /></Button>
      </Stack>
    </>
  );
}

export type ServiceTokenDraft = { name: string; scopes: string };
export const emptyServiceToken = { name: '', scopes: 'catalog:write,content:write' };

export function CreateServiceTokenForm({ returnTo, draft, onDraft }: {
  returnTo: string; draft: ServiceTokenDraft; onDraft: (draft: ServiceTokenDraft) => void;
}) {
  const [state, action, pending] = useRevealAction(async (previous: TokenRevealState, data: FormData) => {
    const result = await createServiceTokenAction(previous, data);
    if (result.token) onDraft(emptyServiceToken);
    return result;
  });
  return (
    <>
      {state.token ? (
        <Alert tone="success">
          <T value={ui.admin.users.tokenforms.tokenCreatedCopyItNowItIs} />{" "}<code>{state.token}</code>
        </Alert>
      ) : null}
      {state.error ? <Alert tone="error"><T value={ui.admin.users.tokenforms.thatTokenActionCouldNotBeCompleted} /></Alert> : null}
      {!state.token && <Stack as="form" data-credential-reveal action={action} onChange={(event: ChangeEvent<HTMLFormElement>) => {
        const data = new FormData(event.currentTarget);
        onDraft({ name: String(data.get('name') ?? ''), scopes: String(data.get('scopes') ?? '') });
      }}>
        <input type="hidden" name="returnTo" value={returnTo} />
        <Input label={<T value={ui.attrs.adminUsersTokenformsInputLabelName} />} id="token-name" name="name" defaultValue={draft.name} required />
        <Input
          label={<T value={ui.attrs.adminUsersTokenformsInputLabelScopes} />}
          id="token-scopes"
          name="scopes"
          defaultValue={draft.scopes}
          required
        />
        <Button variant="primary" disabled={pending}><T value={ui.admin.users.tokenforms.issueToken} /></Button>
      </Stack>}
    </>
  );
}

export function RotateServiceTokenForm({ tokenId, returnTo }: { tokenId: string; returnTo: string }) {
  const [state, action] = useRevealAction(rotateServiceTokenAction);
  return (
    <>
      {state.token ? (
        <Alert tone="success">
          <T value={ui.admin.users.tokenforms.tokenRotatedCopyItNowItIs} />{" "}<code>{state.token}</code>
        </Alert>
      ) : null}
      {state.error ? <Alert tone="error"><T value={ui.admin.users.tokenforms.thatTokenActionCouldNotBeCompleted} /></Alert> : null}
      <Stack as="form" data-credential-reveal action={action}>
        <input type="hidden" name="returnTo" value={returnTo} />
        <input type="hidden" name="tokenId" value={tokenId} />
        <Button><T value={ui.admin.users.tokenforms.rotate} /></Button>
      </Stack>
    </>
  );
}
