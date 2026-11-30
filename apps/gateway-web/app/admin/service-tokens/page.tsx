import { cookies } from 'next/headers';
import { requireAdminPage } from '../../../lib/admin';
import { requestServiceTokens } from '../../../lib/identity-client';
import { ui } from '../../../lib/messages';
import type { ReturnSearchParams } from '../../../lib/return-to';
import { SESSION_COOKIE } from '../../../lib/session';
import { AdminForbidden } from '../../components/AdminForbidden';
import { TokensWorkspace } from './TokensWorkspace';

// Record the observation time with the list so hydration and expiry filters use the same snapshot.
async function loadTokenSnapshot(session?: string) {
  const tokens = session ? await requestServiceTokens(session).catch(() => null) : null;
  return { tokens, now: Date.now() };
}

export default async function ServiceTokensPage({ searchParams }: { searchParams: Promise<ReturnSearchParams> }) {
  if (!(await requireAdminPage('/admin/service-tokens', await searchParams))) {
    return <AdminForbidden title={ui.admin.users.page.serviceTokens} />;
  }
  const token = (await cookies()).get(SESSION_COOKIE)?.value;
  return <TokensWorkspace {...await loadTokenSnapshot(token)} />;
}
