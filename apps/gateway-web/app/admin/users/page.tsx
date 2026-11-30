import { cookies } from 'next/headers';
import { requireAdminPage } from '../../../lib/admin';
import { requestUsers } from '../../../lib/identity-client';
import { ui } from '../../../lib/messages';
import type { ReturnSearchParams } from '../../../lib/return-to';
import { SESSION_COOKIE } from '../../../lib/session';
import { AdminForbidden } from '../../components/AdminForbidden';
import { UsersWorkspace } from './UsersWorkspace';

export default async function AdminUsersPage({ searchParams }: { searchParams: Promise<ReturnSearchParams> }) {
  if (!(await requireAdminPage('/admin/users', await searchParams))) {
    return <AdminForbidden title={ui.forbidden.users} />;
  }
  const token = (await cookies()).get(SESSION_COOKIE)?.value;
  const users = token ? await requestUsers(token).catch(() => null) : null;
  return <UsersWorkspace users={users} />;
}
