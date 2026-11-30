import type { Locator, Page } from '@playwright/test';
import { expect, test } from './fixtures/consent';

const mock = `http://127.0.0.1:${process.env.E2E_MOCK_PORT ?? 4010}`;
const sections = [
  { path: '/admin', en: 'Overview', de: 'Übersicht' },
  { path: '/admin/users', en: 'User accounts', de: 'Benutzerkonten' },
  { path: '/admin/service-tokens', en: 'Service tokens', de: 'Dienst-Tokens' },
  { path: '/admin/settings', en: 'Site settings', de: 'Website-Einstellungen' },
  { path: '/admin/legal/impressum', en: 'Legal pages', de: 'Rechtliche Seiten' },
  { path: '/admin/anonymous-browsing', en: 'Anonymous access', de: 'Anonymer Zugriff' },
];

type Locale = 'de' | 'en';

function adminNav(page: Page, locale: Locale) {
  return page.getByRole('navigation', { name: locale === 'de' ? 'Administrationsbereiche' : 'Administration sections', exact: true });
}

async function visitSection(nav: Locator, path: string, width: number) {
  if (width < 920) {
    const select = nav.getByRole('combobox');
    await select.selectOption(path);
    await expect(select).toHaveValue(path);
  } else {
    const link = nav.locator(`a[href="${path}"]`);
    await link.click();
    await expect(link).toHaveAttribute('aria-current', 'page');
    await expect(nav.getByRole('link')).toHaveCount(6);
  }
}

async function measureToolbarAction(nav: Locator, width: number) {
  const button = (await nav.getByRole('button').boundingBox())!;
  if (width >= 920) {
    const start = (await nav.getByRole('link').first().boundingBox())!;
    const end = (await nav.getByRole('link').last().boundingBox())!;
    expect(start.x).toBeGreaterThanOrEqual(0);
    expect(end.x + end.width).toBeLessThanOrEqual(button.x);
    expect(button.y).toBeLessThan(start.y + start.height);
    expect(button.y + button.height).toBeGreaterThan(start.y);
  }
  return { y: button.y, right: button.x + button.width };
}

async function checkMenuAtWidth(page: Page, locale: Locale, width: number) {
  await page.setViewportSize({ width, height: 900 });
  const nav = adminNav(page, locale);
  const heading = page.getByRole('heading', { level: 1, name: 'Administration', exact: true });
  const actions = [];
  let position: { y: number; height: number } | undefined;
  for (const section of sections) {
    await visitSection(nav, section.path, width);
    await expect(page).toHaveURL(url => url.pathname === section.path);
    const title = page.getByRole('heading', { name: section[locale], level: 2, exact: true });
    await expect(title).toBeVisible();
    await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
    const box = (await nav.boundingBox())!;
    const header = (await heading.boundingBox())!;
    expect(header.y + header.height).toBeLessThanOrEqual(box.y);
    expect((await title.boundingBox())!.y).toBeGreaterThanOrEqual(box.y + box.height - 1);
    position ??= { y: box.y, height: box.height };
    expect(box.y).toBeCloseTo(position.y, 0);
    expect(box.height).toBeCloseTo(position.height, 0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width + 1);
    if (section.path === '/admin/users' || section.path === '/admin/service-tokens') {
      actions.push(await measureToolbarAction(nav, width));
    }
    if (width === 948 && section.path === '/admin/users') {
      const row = page.getByRole('listitem').filter({ hasText: 'local-admin@example.local' });
      const manage = row.getByRole('button', { name: locale === 'de' ? 'Verwalten' : 'Manage', exact: true });
      expect((await row.boundingBox())!.height).toBeLessThanOrEqual(65);
      expect((await manage.boundingBox())!.height).toBeGreaterThanOrEqual(44);
    }
  }
  expect(actions[1].y).toBeCloseTo(actions[0].y, 0);
  expect(actions[1].right).toBeCloseTo(actions[0].right, 0);
}

for (const locale of ['de', 'en'] as const) test.describe(`Administration in ${locale}`, () => {
  test.use({ locale });
  test.beforeEach(async ({ page, request }, testInfo) => {
    expect((await request.post(`${mock}/__reset`)).ok()).toBeTruthy();
    expect((await request.post(`${mock}/__sprint59_content`)).ok()).toBeTruthy();
    await request.post(`${mock}/api/identity/login`, { data: { email: 'local-admin@example.local', password: 'change-me' } });
    await request.post(`${mock}/api/identity/login/mfa`, { data: { challengeToken: 'e2e-mfa-challenge', code: '123456' } });
    await page.context().addCookies([{ name: 'ca_session', value: 'e2e-session-token', url: String(testInfo.project.use.baseURL) }]);
  });

  test('switching sections keeps the heading, toolbar and action in place', async ({ page }) => {
    test.setTimeout(120_000);
    await page.goto('/admin');
    for (const width of [390, 820, 948, 1440]) await checkMenuAtWidth(page, locale, width);
  });

  test('keyboard and pointer settings search focus real fields and retain unsaved configuration', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 900 });
    await page.goto('/admin/users');
    const search = page.getByRole('combobox', { name: locale === 'de' ? 'Einstellungen suchen' : 'Search settings', exact: true });
    const results = page.getByRole('listbox');
    await search.fill('smtp host');
    await expect(results.getByRole('option')).toHaveCount(1);
    await expect(page).toHaveURL(/\/admin\/users$/);
    await search.press('ArrowDown');
    await search.press('Enter');
    await expect(page).toHaveURL(/\/admin\/settings#smtpHost$/);
    const host = page.locator('#smtpHost');
    await expect(host).toBeFocused();
    await host.fill('unsaved.example.test');

    await search.fill('smtp port');
    await results.getByRole('option').first().click();
    await expect(page.locator('#smtpPort')).toBeFocused();
    await expect(host).toHaveValue('unsaved.example.test');
    await search.fill('xyznomatch');
    await expect(results.getByRole('option', { selected: false })).toHaveAttribute('aria-disabled', 'true');
    await search.press('Escape');
    await expect(results).toBeHidden();

    await search.fill('anonymous reading');
    const access = results.locator('a[href$="#anonymous-reading"]');
    await expect(access).toHaveAttribute('target', '_blank');
    const [next] = await Promise.all([page.waitForEvent('popup'), access.click()]);
    try {
      await expect(next.locator('#anonymous-reading')).toBeFocused();
      await expect(host).toHaveValue('unsaved.example.test');
    } finally { await next.close(); }
  });

  test('switching sections from a draft keeps the edited legal text in its original tab', async ({ page }) => {
    await page.goto('/admin/legal/impressum');
    const content = page.locator('#legal-content');
    const draft = (await content.inputValue()) + ' (unpublished edit)';
    await content.fill(draft);
    const nav = adminNav(page, locale);
    for (const width of [1440, 390]) {
      await page.setViewportSize({ width, height: 900 });
      if (width === 390) await nav.getByRole('combobox').selectOption('/admin/users');
      const link = nav.getByRole('link', { name: width === 390
        ? (locale === 'de' ? /In neuem Tab öffnen/ : /Open in new tab/)
        : (locale === 'de' ? 'Benutzer' : 'Users'), exact: width !== 390 });
      await expect(link).toHaveAttribute('target', '_blank');
      await expect(nav.getByText(locale === 'de' ? /ungespeicherten Änderungen/i : /unsaved changes/i)).toBeVisible();
      const [next] = await Promise.all([page.waitForEvent('popup'), link.click()]);
      try {
        await expect(next).toHaveURL(/\/admin\/users$/);
        await expect(next.getByRole('heading', { name: locale === 'de' ? 'Benutzerkonten' : 'User accounts' })).toBeVisible();
        await expect(page).toHaveURL(/\/admin\/legal\/impressum$/);
        await expect(content).toHaveValue(draft);
      } finally { await next.close(); }
    }
  });

  test('disabling and re-enabling anonymous access preserves the edited limits', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto('/admin');
    const nav = adminNav(page, locale);
    await visitSection(nav, '/admin/anonymous-browsing', 1440);
    const allowed = page.locator('#anonymous-reading');
    const requests = page.locator('#perIpRequests');
    await allowed.check();
    await requests.fill('357');
    await allowed.uncheck();
    await expect(requests).toBeDisabled();
    await expect(requests).toHaveValue('357');
    await expect(page.locator('main').getByRole('status')).toContainText('0');
    await allowed.check();
    await expect(requests).toBeEnabled();
    await expect(requests).toHaveValue('357');
    const users = nav.getByRole('link', { name: locale === 'de' ? 'Benutzer' : 'Users', exact: true });
    await expect(users).toHaveAttribute('target', '_blank');
    const [next] = await Promise.all([page.waitForEvent('popup'), users.click()]);
    try {
      await expect(next).toHaveURL(/\/admin\/users$/);
      await expect(requests).toHaveValue('357');
    } finally { await next.close(); }
  });
});
