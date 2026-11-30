// @vitest-environment node
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { cookies } from 'next/headers';
import { requireAdminPage } from '../../../lib/admin';
import { requestServiceTokens, requestUsers } from '../../../lib/identity-client';
import { AdminForbidden } from '../../components/AdminForbidden';
import TokensPage from '../service-tokens/page';
import UsersPage from './page';

vi.mock('next/headers', () => ({ cookies: vi.fn() }));
vi.mock('../../../lib/admin', () => ({ requireAdminPage: vi.fn() }));
vi.mock('../../../lib/identity-client', () => ({ requestUsers: vi.fn(), requestServiceTokens: vi.fn() }));
vi.mock('./UsersWorkspace', () => ({ UsersWorkspace: () => null }));
vi.mock('../service-tokens/TokensWorkspace', () => ({ TokensWorkspace: () => null }));
vi.mock('../../components/AdminForbidden', () => ({ AdminForbidden: () => null }));

const params = { q: 'name', status: 'active' };
const props = { searchParams: Promise.resolve(params) };

describe('admin collection route authorization and independent data loading', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(requireAdminPage).mockResolvedValue({ id: 'admin', roles: ['admin'], email: 'admin@example.test' });
    vi.mocked(cookies).mockResolvedValue({ get: () => ({ value: 'session' }) } as unknown as Awaited<ReturnType<typeof cookies>>);
  });

  it.each([
    { page: UsersPage, path: '/admin/users', load: requestUsers, field: 'users' },
    { page: TokensPage, path: '/admin/service-tokens', load: requestServiceTokens, field: 'tokens' },
  ])('loads $path with its specific query and represents only its own service failures', async ({ page, path, load, field }) => {
    vi.mocked(requireAdminPage).mockResolvedValueOnce(null);
    expect((await page(props)).type).toBe(AdminForbidden);
    expect(cookies).not.toHaveBeenCalled();
    vi.mocked(load).mockResolvedValueOnce([]);
    expect((await page(props)).props[field]).toEqual([]);
    expect(load).toHaveBeenCalledWith('session');
    vi.mocked(load).mockRejectedValueOnce(new Error('unavailable'));
    expect((await page(props)).props[field]).toBeNull();
    vi.mocked(cookies).mockResolvedValueOnce({ get: () => undefined } as unknown as Awaited<ReturnType<typeof cookies>>);
    expect((await page(props)).props[field]).toBeNull();
    expect(load).toHaveBeenCalledTimes(2);
    expect(requireAdminPage).toHaveBeenCalledWith(path, params);
    expect(load === requestUsers ? requestServiceTokens : requestUsers).not.toHaveBeenCalled();
  });
});
