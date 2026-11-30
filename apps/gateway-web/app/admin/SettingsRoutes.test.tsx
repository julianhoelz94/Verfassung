import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, expect, it, vi } from 'vitest';
import { requireAdminPage } from '../../lib/admin';
import { requestAdminAnonymousBrowsingPolicy } from '../../lib/anonymous-browsing-policy';
import { setupRequest } from '../../lib/deployment-setup';
import { requestIdentitySettings } from '../../lib/identity-client';
import { requestAdminSwaggerAccessPolicy } from '../../lib/swagger-access';
import { translationSiteSettings } from '../../lib/content-translation';
import { MailSettings } from './settings/MailSettings';
import { AdminWorkspace } from './AdminWorkspace';
import AnonymousBrowsingPage from './anonymous-browsing/page';
import IdentitySettingsPage from './settings/page';

vi.mock('next/headers', () => ({ cookies: async () => ({ get: () => ({ value: 'session' }) }) }));
vi.mock('next/navigation', () => ({ useRouter: () => ({}), usePathname: () => '/admin/settings' }));
vi.mock('../../lib/admin', () => ({ requireAdminPage: vi.fn() }));
vi.mock('../../lib/session', () => ({ currentUser: async () => ({ email: 'admin@example.org' }), SESSION_COOKIE: 'session' }));
vi.mock('../../lib/identity-client', () => ({ requestIdentitySettings: vi.fn() }));
vi.mock('../../lib/anonymous-browsing-policy', () => ({ requestAdminAnonymousBrowsingPolicy: vi.fn() }));
vi.mock('../../lib/deployment-setup', () => ({ setupRequest: vi.fn() }));
vi.mock('../../lib/swagger-access', () => ({ requestAdminSwaggerAccessPolicy: vi.fn() }));
vi.mock('../../lib/content-translation', () => ({ translationSiteSettings: vi.fn() }));

const mailSettings = {
    selfRegistrationEnabled: true, mailEnabled: true, mailFrom: 'mail@example.org', mailFromName: 'Atlas',
    mailPublicBaseUrl: 'https://example.org', smtpHost: 'mail.example.org', smtpPort: 587, smtpUsername: 'sender',
    smtpPasswordSet: true, smtpAuth: true, smtpStarttls: true, smtpSsl: false,
  };

async function render(page: typeof IdentitySettingsPage | typeof AnonymousBrowsingPage, searchParams: Record<string, string> = {}) {
  const element = await page({ searchParams: Promise.resolve(searchParams) });
  return new DOMParser().parseFromString(renderToStaticMarkup(element), 'text/html');
}

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(requireAdminPage).mockResolvedValue({ id: 'admin', email: 'admin@example.org', roles: ['admin'] });
});

it('keeps setup and settings return links with the access policy and rejects other destinations', async () => {
  const rate = { requests: 10, windowValue: 1, windowUnit: 'minutes' } as const;
  vi.mocked(requestAdminAnonymousBrowsingPolicy).mockResolvedValue({ allowed: true, perIp: rate, total: rate });
  for (const [returnTo, fragment] of [['/setup', '#preferences'], ['/admin/settings', '#general']]) {
    const doc = await render(AnonymousBrowsingPage, { returnTo, saved: '1' });
    expect(doc.querySelector('nav a[aria-current=page]')?.getAttribute('href')).toBe('/admin/anonymous-browsing');
    expect(doc.querySelector(`a[href="${returnTo}${fragment}"]`)).not.toBeNull();
    expect(doc.querySelector('form input[name=returnTo]')?.getAttribute('value')).toBe(returnTo);
    expect(doc.querySelector('input[name=perIpRequests]')?.getAttribute('value')).toBe('10');
  }
  const doc = await render(AnonymousBrowsingPage, { returnTo: '/outside', error: 'invalid' });
  expect(doc.querySelector('input[name=returnTo]')).toBeNull();
  expect(doc.querySelector('a[href^="/outside"]')).toBeNull();
});

it('renders independent settings forms and anchor navigation in the shared workspace', async () => {
  vi.mocked(setupRequest).mockResolvedValue({
    status: { completed: true, tlsMode: 'external-proxy', publicUrl: 'https://example.org' },
    languages: { supported: ['de', 'en'], enabled: ['de', 'en'], defaultLanguage: 'de', managed: false },
    preferences: { mailDeferred: false, accessReviewed: true, enabledLanguages: ['de', 'en'], defaultLanguage: 'de' },
    settings: [], required: [], completedAt: null, legacyInstallation: false,
  });
  vi.mocked(requestIdentitySettings).mockResolvedValue(mailSettings);
  vi.mocked(translationSiteSettings).mockResolvedValue({ provider: 'deepl', sharedKeyConfigured: true, sharedGoogleCharactersUsed: 0, sharedGoogleCharacterLimit: 100 });
  vi.mocked(requestAdminSwaggerAccessPolicy).mockResolvedValue({ enabled: true });
  const doc = await render(IdentitySettingsPage, { saved: '1', tested: '1' });
  expect(doc.querySelector('main[data-template=settings] nav [aria-current=page]')?.getAttribute('href')).toBe('/admin/settings');
  for (const id of ['general', 'connection', 'email', 'translation', 'api-documentation']) {
    expect(doc.getElementById(id)).not.toBeNull();
    expect(doc.querySelector(`a[href="#${id}"]`)).not.toBeNull();
  }
  expect(doc.querySelector('#smtpHost')?.getAttribute('value')).toBe('mail.example.org');
  expect(doc.querySelector('input[name="swaggerEnabled"]')?.hasAttribute('checked')).toBe(true);
  expect(doc.querySelector('form form')).toBeNull();
});

it('never reads protected settings or shows administration navigation after access is denied', async () => {
  vi.mocked(requireAdminPage).mockResolvedValue(null);
  for (const page of [IdentitySettingsPage, AnonymousBrowsingPage]) {
    expect((await render(page)).querySelector('nav')).toBeNull();
  }
  expect(requestAdminAnonymousBrowsingPolicy).not.toHaveBeenCalled();
  expect(requestIdentitySettings).not.toHaveBeenCalled();
});

it('keeps the menu accessible during settings service outages', async () => {
  for (const mock of [setupRequest, requestIdentitySettings, translationSiteSettings, requestAdminSwaggerAccessPolicy, requestAdminAnonymousBrowsingPolicy]) {
    vi.mocked(mock).mockRejectedValue(new Error('unavailable'));
  }
  for (const page of [IdentitySettingsPage, AnonymousBrowsingPage]) {
    const doc = await render(page, { error: 'update' });
    expect(doc.querySelector('main nav a[aria-current=page]')).not.toBeNull();
    expect(doc.querySelector('[role=alert]')).not.toBeNull();
  }
});

it('protects the original tab after a real registration-setting change and releases it when reverted', async () => {
  const host = document.createElement('div');
  document.body.append(host);
  const root = createRoot(host);
  try {
    await act(async () => root.render(
      <AdminWorkspace section="settings">
        <MailSettings settings={mailSettings} email="admin@example.org" returnTo="/admin/settings" />
      </AdminWorkspace>,
    ));
    const setting = host.querySelector<HTMLInputElement>('#selfRegistrationEnabled')!;
    const users = host.querySelector<HTMLAnchorElement>('nav a[href="/admin/users"]')!;
    expect(setting.checked).toBe(true);
    await act(async () => setting.click());
    expect(setting.checked).toBe(false);
    expect(users.target).toBe('_blank');
    await act(async () => setting.click());
    expect(setting.checked).toBe(true);
    expect(users.target).toBe('');
  } finally {
    await act(async () => root.unmount());
    host.remove();
  }
});
