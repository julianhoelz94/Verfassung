'use server';

import { cookies } from 'next/headers';
import { redirect } from 'next/navigation';
import { revalidatePath } from 'next/cache';
import {
  IdentityApiError,
  requestAcceptInvite,
  requestChangePassword,
  requestConfirmMfaEnroll,
  requestConfirmReset,
  requestDisableUser,
  requestEnableUser,
  requestInvite,
  requestIssueReset,
  requestPasswordReset,
  requestRegenerateRecovery,
  requestRevokeMfa,
  requestStartMfaEnroll,
  requestStepUp,
  requestUpdateRoles,
  requestCreateServiceToken,
  requestRotateServiceToken,
  requestRevokeServiceToken,
  requestCreateMcpKey,
  requestRotateMcpKey,
  requestRevokeMcpKey,
  requestRevokeOAuthGrant,
  requestUpdateLanguagePreference,
} from '../../lib/identity-client';
import { requireAdminUser } from '../../lib/admin';
import { safeReturnTo } from '../../lib/return-to';
import { identityRequestFetch } from '../../lib/identity-request';
import { SESSION_COOKIE, setChallengeCookie } from '../../lib/session';
import { updateTranslationUserSettings } from '../../lib/content-translation';

async function tokenOrRedirect(): Promise<string> {
  const token = (await cookies()).get(SESSION_COOKIE)?.value;
  if (!token) {
    redirect('/login');
  }
  return token;
}

const usersPath = '/admin/users';
const serviceTokensPath = '/admin/service-tokens';

function adminReturn(form: FormData, path: string, result?: 'success' | 'error') {
  const target = new URL(safeReturnTo(String(form.get('returnTo') ?? ''), path), 'http://atlas.local');
  const params = new URLSearchParams();
  if (target.pathname === path) {
    for (const key of ['q', 'status', 'role', 'create', 'manage']) {
      const value = target.searchParams.get(key);
      if (value && !(result === 'success' && (key === 'create' || key === 'manage'))) params.set(key, value);
    }
  }
  if (result === 'error') params.set('error', '1');
  return path + (params.size ? '?' + params.toString() : '');
}

function requireFreshProof(error: unknown, form: FormData, path: string) {
  if (error instanceof IdentityApiError && error.code === 'step_up_required') {
    redirect(`/account/step-up?returnTo=${encodeURIComponent(adminReturn(form, path))}`);
  }
}

async function requireAdminToken(path = usersPath): Promise<string> {
  await requireAdminUser(path + '?error=forbidden');
  return tokenOrRedirect();
}

export async function changePasswordAction(formData: FormData): Promise<string> {
  const token = (await cookies()).get(SESSION_COOKIE)?.value;
  if (!token) return '/login';
  try {
    await requestChangePassword(
      token,
      String(formData.get('currentPassword') ?? ''),
      String(formData.get('newPassword') ?? ''),
      await identityRequestFetch(),
    );
  } catch {
    return '/account?error=1';
  }
  return '/account?saved=1';
}

export async function updateLanguagePreferenceAction(formData: FormData): Promise<boolean> {
  const token = await tokenOrRedirect();
  const preference = String(formData.get('languagePreference') ?? '');
  if (preference !== 'auto' && preference !== 'en' && preference !== 'de') {
    return false;
  }
  try {
    await requestUpdateLanguagePreference(token, preference);
  } catch {
    return false;
  }
  revalidatePath('/', 'layout');
  return true;
}

export async function updateContentTranslationPreferenceAction(formData: FormData): Promise<void> {
  const token = await tokenOrRedirect();
  try {
    await updateTranslationUserSettings(token, {
      alwaysTranslate: formData.get('alwaysTranslate') === 'on',
      personalGoogleKey: String(formData.get('personalGoogleKey') ?? ''),
      clearPersonalGoogleKey: formData.get('clearPersonalGoogleKey') === 'on',
    });
  } catch {
    redirect('/account?error=translation');
  }
  revalidatePath('/account');
  redirect('/account?translationSaved=1');
}

export async function requestResetAction(formData: FormData): Promise<void> {
  await requestPasswordReset(String(formData.get('email') ?? ''), await identityRequestFetch()).catch(() => undefined);
  redirect('/reset?sent=1');
}

export async function confirmResetAction(formData: FormData): Promise<void> {
  try {
    await requestConfirmReset(String(formData.get('token') ?? ''), String(formData.get('newPassword') ?? ''), await identityRequestFetch());
  } catch {
    redirect('/reset?error=1');
  }
  redirect('/login');
}

export async function acceptInviteAction(formData: FormData): Promise<void> {
  const inviteToken = String(formData.get('token') ?? '');
  try {
    await requestAcceptInvite(inviteToken, String(formData.get('password') ?? ''), await identityRequestFetch());
  } catch {
    redirect(`/invite?token=${encodeURIComponent(inviteToken)}&error=1`);
  }
  redirect('/login');
}

function parseRoles(formData: FormData, fallback = ''): string[] {
  const selected = formData.getAll('role').map(String).filter(Boolean);
  if (selected.length) return selected;
  return String(formData.get('roles') ?? fallback)
    .split(',')
    .map((role) => role.trim())
    .filter(Boolean);
}

export type TokenRevealState = {
  token?: string;
  error?: boolean;
};

export async function inviteUserAction(
  _prev: TokenRevealState,
  formData: FormData,
): Promise<TokenRevealState> {
  const token = await requireAdminToken();
  const roles = parseRoles(formData, 'viewer');
  try {
    const created = await requestInvite(token, String(formData.get('email') ?? ''), roles);
    revalidatePath(usersPath);
    return { token: created.inviteToken };
  } catch (error) {
    requireFreshProof(error, formData, usersPath);
    return { error: true };
  }
}

export async function disableUserAction(formData: FormData): Promise<void> {
  const token = await requireAdminToken();
  try {
    await requestDisableUser(token, String(formData.get('userId') ?? ''));
  } catch (error) {
    requireFreshProof(error, formData, usersPath);
    redirect(adminReturn(formData, usersPath, 'error'));
  }
  revalidatePath(usersPath);
  redirect(adminReturn(formData, usersPath, 'success'));
}

export async function enableUserAction(formData: FormData): Promise<void> {
  const token = await requireAdminToken();
  try {
    await requestEnableUser(token, String(formData.get('userId') ?? ''));
  } catch (error) {
    requireFreshProof(error, formData, usersPath);
    redirect(adminReturn(formData, usersPath, 'error'));
  }
  revalidatePath(usersPath);
  redirect(adminReturn(formData, usersPath, 'success'));
}

export async function issueResetAction(
  _prev: TokenRevealState,
  formData: FormData,
): Promise<TokenRevealState> {
  const token = await requireAdminToken();
  try {
    const issued = await requestIssueReset(token, String(formData.get('userId') ?? ''));
    return { token: issued.resetToken };
  } catch (error) {
    requireFreshProof(error, formData, usersPath);
    return { error: true };
  }
}

/**
 * Recovery codes are bearer credentials: they are returned as form state and rendered
 * once by the submitting form, never carried in a redirect URL (history, proxy logs).
 */
export type RecoveryRevealState = {
  recoveryCodes?: string[];
  error?: boolean;
};

export async function startMfaEnrollAction(password: string): Promise<boolean> {
  const token = await tokenOrRedirect();
  let challengeToken: string;
  try {
    const started = await requestStartMfaEnroll(undefined, token, password, await identityRequestFetch());
    challengeToken = started.challengeToken;
  } catch {
    return false;
  }
  // Same httpOnly cookie the login enrollment flow uses; keeps the challenge out of the URL.
  await setChallengeCookie(challengeToken);
  return true;
}

export async function confirmAccountMfaAction(
  _prev: RecoveryRevealState,
  formData: FormData,
): Promise<RecoveryRevealState> {
  const token = await tokenOrRedirect();
  try {
    const confirmed = await requestConfirmMfaEnroll(
      String(formData.get('code') ?? ''),
      String(formData.get('challengeToken') ?? ''),
      token,
      await identityRequestFetch(),
    );
    return { recoveryCodes: confirmed.recoveryCodes };
  } catch {
    return { error: true };
  }
}

export async function revokeMfaAction(formData: FormData): Promise<void> {
  const token = await tokenOrRedirect();
  try {
    await requestRevokeMfa(token, String(formData.get('code') ?? ''), await identityRequestFetch());
  } catch {
    redirect('/account?error=mfa');
  }
  redirect('/account?mfaRevoked=1');
}

export async function regenerateRecoveryAction(
  _prev: RecoveryRevealState,
  formData: FormData,
): Promise<RecoveryRevealState> {
  const token = await tokenOrRedirect();
  try {
    const result = await requestRegenerateRecovery(token, String(formData.get('code') ?? ''), await identityRequestFetch());
    return { recoveryCodes: result.recoveryCodes };
  } catch {
    return { error: true };
  }
}

export async function stepUpAction(formData: FormData): Promise<void> {
  const token = await tokenOrRedirect();
  const returnTo = safeReturnTo(String(formData.get('returnTo') ?? '/account'), '/account');
  try {
    await requestStepUp(token, String(formData.get('code') ?? ''), await identityRequestFetch());
  } catch {
    redirect(`/account/step-up?error=1&returnTo=${encodeURIComponent(returnTo)}`);
  }
  redirect(returnTo);
}

export async function updateRolesAction(formData: FormData): Promise<void> {
  const token = await requireAdminToken();
  const userId = String(formData.get('userId') ?? '');
  const roles = parseRoles(formData);
  try {
    await requestUpdateRoles(token, userId, roles);
  } catch (error) {
    requireFreshProof(error, formData, usersPath);
    redirect(adminReturn(formData, usersPath, 'error'));
  }
  revalidatePath(usersPath);
  redirect(adminReturn(formData, usersPath, 'success'));
}

export async function createServiceTokenAction(
  _prev: TokenRevealState,
  formData: FormData,
): Promise<TokenRevealState> {
  const token = await requireAdminToken(serviceTokensPath);
  const name = String(formData.get('name') ?? '').trim();
  const scopes = String(formData.get('scopes') ?? '')
    .split(',')
    .map((scope) => scope.trim())
    .filter(Boolean);
  try {
    const created = await requestCreateServiceToken(token, name, scopes);
    revalidatePath(serviceTokensPath);
    return { token: created.token };
  } catch (error) {
    requireFreshProof(error, formData, serviceTokensPath);
    return { error: true };
  }
}

export async function rotateServiceTokenAction(
  _prev: TokenRevealState,
  formData: FormData,
): Promise<TokenRevealState> {
  const token = await requireAdminToken(serviceTokensPath);
  try {
    const rotated = await requestRotateServiceToken(token, String(formData.get('tokenId') ?? ''));
    revalidatePath(serviceTokensPath);
    return { token: rotated.token };
  } catch (error) {
    requireFreshProof(error, formData, serviceTokensPath);
    return { error: true };
  }
}

export async function revokeServiceTokenAction(formData: FormData): Promise<void> {
  const token = await requireAdminToken(serviceTokensPath);
  try {
    await requestRevokeServiceToken(token, String(formData.get('tokenId') ?? ''));
  } catch (error) {
    requireFreshProof(error, formData, serviceTokensPath);
    redirect(adminReturn(formData, serviceTokensPath, 'error'));
  }
  revalidatePath(serviceTokensPath);
  redirect(adminReturn(formData, serviceTokensPath, 'success'));
}

export async function createMcpKeyAction(_prev: TokenRevealState, formData: FormData): Promise<TokenRevealState> {
  const token = await tokenOrRedirect();
  try {
    const created = await requestCreateMcpKey(token, String(formData.get('name') ?? ''), formData.get('importEnabled') === 'on');
    return { token: created.token };
  } catch (error) {
    if (error instanceof IdentityApiError && error.code === 'step_up_required') {
      redirect('/account/step-up?returnTo=%2Faccount');
    }
    return { error: true };
  }
}

export async function rotateMcpKeyAction(_prev: TokenRevealState, formData: FormData): Promise<TokenRevealState> {
  const token = await tokenOrRedirect();
  try {
    const rotated = await requestRotateMcpKey(token, String(formData.get('keyId') ?? ''));
    return { token: rotated.token };
  } catch (error) {
    if (error instanceof IdentityApiError && error.code === 'step_up_required') {
      redirect('/account/step-up?returnTo=%2Faccount');
    }
    return { error: true };
  }
}

export async function revokeMcpKeyAction(formData: FormData): Promise<void> {
  const token = await tokenOrRedirect();
  try {
    await requestRevokeMcpKey(token, String(formData.get('keyId') ?? ''));
  } catch {
    redirect('/account?error=key');
  }
  redirect('/account');
}

export async function revokeOAuthGrantAction(formData: FormData): Promise<void> {
  const token = await tokenOrRedirect();
  try {
    await requestRevokeOAuthGrant(token, String(formData.get('clientId') ?? ''));
  } catch {
    redirect('/account?error=oauth');
  }
  redirect('/account');
}
