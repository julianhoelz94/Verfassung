import { act, type ReactNode } from 'react';
import { fireEvent, getByLabelText, getByRole, queryByRole } from '@testing-library/dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AdminUser, ServiceToken } from '../../../lib/identity-client';
import { button, change, click, mount } from '../../../test/dom';
import { createServiceTokenAction, inviteUserAction, rotateServiceTokenAction } from '../../account/actions';
import { TokensWorkspace } from '../service-tokens/TokensWorkspace';
import { UsersWorkspace } from './UsersWorkspace';

const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock('next/navigation', () => ({ useSearchParams: () => new URLSearchParams(window.location.search), useRouter: () => router }));
vi.mock('../AdminWorkspace', () => ({ AdminWorkspace: ({ action, children }: { action: ReactNode; children: ReactNode }) => <main>{action}{children}</main> }));
vi.mock('../../account/actions', () => ({
  inviteUserAction: vi.fn(), issueResetAction: vi.fn(), disableUserAction: vi.fn(), enableUserAction: vi.fn(),
  updateRolesAction: vi.fn(), createServiceTokenAction: vi.fn(), rotateServiceTokenAction: vi.fn(), revokeServiceTokenAction: vi.fn(),
}));

const users: AdminUser[] = ['active', 'pending_confirmation', 'invited', 'disabled'].map((status, i) => ({
  id: String(i), email: status + '@example.test', status, enabled: status === 'active', roles: ['viewer'], createdAt: '2025-01-01',
}));
const tokens: ServiceToken[] = ['current', 'old', 'cancelled'].map(name => ({
  id: name, name, scopes: [name + ':write'], createdAt: '2025-01-01', expiresAt: name === 'old' ? '2025-01-05' : '2027-01-05',
  revokedAt: name === 'cancelled' ? '2025-03-01' : null,
}));

describe('admin account and token management', () => {
  let view: Awaited<ReturnType<typeof mount>>;
  const people = () => <UsersWorkspace users={users} />;
  const services = () => <TokensWorkspace tokens={tokens} now={Date.parse('2026-01-01')} />;
  beforeEach(() => {
    window.history.replaceState(null, '', '/admin/users');
    for (const method of ['showModal', 'close']) {
      Object.defineProperty(HTMLDialogElement.prototype, method, { configurable: true, value(this: HTMLDialogElement) { this.open = method === 'showModal'; } });
    }
  });
  afterEach(async () => { await view.close(); });

  it('resolves bookmarks to the original form controls and preserves the list query', async () => {
    window.history.replaceState(null, '', '/admin/users?q=editor#user-search');
    view = await mount(people());
    expect(view.host.querySelector('#user-search')).toBeTruthy();
    window.history.replaceState(null, '', '/admin/users?q=editor#email');
    await act(async () => { window.dispatchEvent(new HashChangeEvent('hashchange')); });
    await view.render(people());
    expect(location.search).toBe('?q=editor&create=1');
    expect(document.activeElement?.id).toBe('email');
    for (const field of ['token-name', 'token-scopes']) {
      window.history.replaceState(null, '', '/admin/users?q=editor#' + field);
      await act(async () => { window.dispatchEvent(new HashChangeEvent('hashchange')); });
      expect(router.replace).toHaveBeenCalledWith('/admin/service-tokens?q=editor&create=1#' + field, { scroll: false });
    }
  });

  it('groups every account status, manages each permitted operation and retains filter URLs', async () => {
    view = await mount(people());
    const { host } = view;
    expect(host.querySelectorAll('[data-account]')).toHaveLength(4);
    await change(getByRole(host, 'searchbox') as HTMLInputElement, 'active@');
    await view.render(people());
    expect(location.search).toBe('?q=active%40');
    expect(host.querySelectorAll('[data-account]')).toHaveLength(1);
    await click(button(host, 'Manage'));
    await view.render(people());
    const dialog = getByRole(host, 'dialog', { name: 'Manage account' });
    expect(dialog.querySelector('input[name=returnTo]')?.getAttribute('value')).toContain('q=active%40&manage=0');
    expect(button(dialog, 'Issue reset token')).toBeTruthy();
    await click(button(dialog, 'Disable'));
    expect(button(dialog, 'Confirm disable')).toBeTruthy();
    await click(button(dialog, 'Cancel'));
    await act(async () => { fireEvent(dialog, new Event('cancel')); });
    await view.render(people());
    expect(queryByRole(host, 'dialog')).toBeNull();
    expect(location.search).toBe('?q=active%40');
    for (const index of [1, 2, 3]) {
      window.history.replaceState(null, '', '/admin/users?manage=' + index);
      await view.render(people());
      const account = getByRole(host, 'dialog');
      expect(account.textContent).toContain(users[index].email);
      expect(queryByRole(account, 'button', { name: 'Disable' })).toBeNull();
      if (index === 3) expect(button(account, 'Activate')).toBeTruthy();
    }
  });

  it('combines account filters and removes their chips without disturbing other filters', async () => {
    view = await mount(people());
    const { host } = view;
    await click(button(host, 'Filters'));
    await change(getByLabelText(host, 'Role') as HTMLSelectElement, 'viewer');
    await view.render(people());
    await change(getByLabelText(host, 'Status') as HTMLSelectElement, 'invited');
    await view.render(people());
    expect(host.querySelectorAll('[data-account]')).toHaveLength(1);
    await click(getByRole(host, 'button', { name: /Remove filter: Status/ }));
    await view.render(people());
    expect(location.search).toBe('?role=viewer');
    expect(host.querySelectorAll('[data-account]')).toHaveLength(4);
  });

  it('retains an unfinished invitation while the dialog is closed', async () => {
    view = await mount(people());
    const { host } = view;
    await click(button(host, 'Invite person'));
    await view.render(people());
    await change(getByLabelText(host, 'Email') as HTMLInputElement, 'draft@example.test');
    await click(getByRole(host, 'checkbox', { name: 'Editor' }));
    await click(getByRole(host, 'button', { name: 'Close' }));
    await view.render(people());
    await click(button(host, 'Invite person'));
    await view.render(people());
    expect((getByLabelText(host, 'Email') as HTMLInputElement).value).toBe('draft@example.test');
    expect((getByRole(host, 'checkbox', { name: 'Editor' }) as HTMLInputElement).checked).toBe(true);
  });

  it('keeps real expiry, revocation, search by scope, and confirmation separate', async () => {
    window.history.replaceState(null, '', '/admin/service-tokens');
    view = await mount(services());
    const { host } = view;
    expect(getByRole(host, 'heading', { name: 'Expired' })).toBeTruthy();
    await change(getByRole(host, 'searchbox') as HTMLInputElement, 'old:write');
    await view.render(services());
    expect(host.querySelectorAll('[data-token]')).toHaveLength(1);
    await click(button(host, 'Manage'));
    await view.render(services());
    const dialog = getByRole(host, 'dialog');
    expect(button(dialog, 'Rotate')).toBeTruthy();
    await click(button(dialog, 'Revoke'));
    expect(button(dialog, 'Confirm revocation')).toBeTruthy();
    window.history.replaceState(null, '', '/admin/service-tokens?manage=cancelled');
    await view.render(services());
    expect(queryByRole(getByRole(host, 'dialog'), 'button', { name: 'Rotate' })).toBeNull();
  });

  it('opens the token creation form with default scopes and retains a name and scopes on dismissal', async () => {
    window.history.replaceState(null, '', '/admin/service-tokens');
    view = await mount(services());
    const { host } = view;
    await click(button(host, 'Create token'));
    await view.render(services());
    await change(getByRole(host, 'textbox', { name: 'Name' }) as HTMLInputElement, 'Indexer');
    await change(getByRole(host, 'textbox', { name: /Scopes/ }) as HTMLInputElement, 'catalog:read');
    await click(getByRole(host, 'button', { name: 'Close' }));
    await view.render(services());
    await click(button(host, 'Create token'));
    await view.render(services());
    expect((getByRole(host, 'textbox', { name: 'Name' }) as HTMLInputElement).value).toBe('Indexer');
    expect((getByRole(host, 'textbox', { name: /Scopes/ }) as HTMLInputElement).value).toBe('catalog:read');
  });

  it('submits the typed email and exact selected roles during a pending invitation', async () => {
    let finish!: (value: { token: string }) => void;
    vi.mocked(inviteUserAction).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    window.history.replaceState(null, '', '/admin/users?create=1');
    view = await mount(people());
    const { host } = view;
    await change(getByRole(host, 'textbox', { name: 'Email' }) as HTMLInputElement, 'invited@example.test');
    await click(getByRole(host, 'checkbox', { name: 'Reader' }));
    await click(getByRole(host, 'checkbox', { name: 'Reviewer' }));
    await click(button(host, 'Send invite'));
    const submitted = vi.mocked(inviteUserAction).mock.calls[0][1];
    expect(submitted.get('email')).toBe('invited@example.test');
    expect(submitted.getAll('role')).toEqual(['reviewer']);
    const close = getByRole(host, 'button', { name: 'Close' }) as HTMLButtonElement;
    expect(close.disabled).toBe(true);
    await act(async () => { finish({ token: 'invitation-receipt' }); });
    expect(host.querySelector('code')?.textContent).toBe('invitation-receipt');
    expect(close.disabled).toBe(false);
  });

  it('retains failed token input for retry, then discards the revealed secret and submitted draft', async () => {
    vi.mocked(createServiceTokenAction).mockResolvedValueOnce({ error: true }).mockResolvedValueOnce({ token: 'private-created-secret' });
    window.history.replaceState(null, '', '/admin/service-tokens?create=1');
    view = await mount(services());
    const { host } = view;
    const name = getByRole(host, 'textbox', { name: 'Name' }) as HTMLInputElement;
    await change(name, 'Index worker');
    await change(getByRole(host, 'textbox', { name: /Scopes/ }) as HTMLInputElement, 'search:write');
    await click(button(host, 'Issue token'));
    const submitted = vi.mocked(createServiceTokenAction).mock.calls[0][1];
    expect(submitted.get('name')).toBe('Index worker');
    expect(submitted.get('scopes')).toBe('search:write');
    expect(name.value).toBe('Index worker');
    expect(host.textContent).toContain('could not be completed');
    await click(button(host, 'Issue token'));
    expect(host.querySelector('code')?.textContent).toBe('private-created-secret');
    await click(getByRole(host, 'button', { name: 'Close' }));
    await view.render(services());
    await click(button(host, 'Create token'));
    await view.render(services());
    expect(host.querySelector('code')).toBeNull();
    expect((getByRole(host, 'textbox', { name: 'Name' }) as HTMLInputElement).value).toBe('');
  });

  it('guards a pending credential reveal against Escape, Close and competing writes', async () => {
    let finish!: (value: { token: string }) => void;
    vi.mocked(rotateServiceTokenAction).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    window.history.replaceState(null, '', '/admin/service-tokens');
    view = await mount(services());
    const { host } = view;
    const trigger = button(host.querySelector('[data-token="current"]')!, 'Manage');
    trigger.focus();
    await click(trigger);
    await view.render(services());
    const dialog = getByRole(host, 'dialog');
    const rotate = button(dialog, 'Rotate');
    await click(rotate);
    const submitted = vi.mocked(rotateServiceTokenAction).mock.calls[0][1];
    expect(submitted.get('tokenId')).toBe('current');
    expect(submitted.get('returnTo')).toBe('/admin/service-tokens?manage=current');
    const close = getByRole(dialog, 'button', { name: 'Close' }) as HTMLButtonElement;
    expect(close.disabled).toBe(true);
    expect(button(dialog, 'Revoke').closest('[inert]')).toBeTruthy();
    await click(close);
    await act(async () => { fireEvent(dialog, new Event('cancel')); });
    expect(location.search).toContain('manage=current');
    await act(async () => { finish({ token: 'returned-once' }); });
    expect(dialog.querySelector('code')?.textContent).toBe('returned-once');
    expect(close.disabled).toBe(false);
    await click(close);
    await view.render(services());
    expect(host.querySelector('code')).toBeNull();
    expect(document.activeElement).toBe(trigger);
  });

  it('reports unreadable lists separately from empty results and routes command errors visibly', async () => {
    window.history.replaceState(null, '', '/admin/users?error=forbidden');
    view = await mount(<UsersWorkspace users={null} />);
    expect(view.host.textContent).toContain('Administrator role required');
    expect(view.host.textContent).toContain('could not be loaded');
    await view.render(<UsersWorkspace users={[]} />);
    expect(view.host.textContent).toContain('No users match these filters');
    window.history.replaceState(null, '', '/admin/service-tokens?error=1');
    await view.render(<TokensWorkspace tokens={null} now={0} />);
    expect(view.host.textContent).toContain('Service tokens could not be loaded');
    expect(getByRole(view.host, 'link', { name: 'Try again' })).toBeTruthy();
    await view.render(<TokensWorkspace tokens={[]} now={0} />);
    expect(view.host.textContent).toContain('No matching service tokens');
  });
});
