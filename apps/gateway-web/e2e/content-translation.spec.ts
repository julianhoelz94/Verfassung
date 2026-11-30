import { expect, test } from './fixtures/consent';

const mockOrigin = `http://127.0.0.1:${process.env.E2E_MOCK_PORT ?? 4010}`;
const reader = '/countries/DE/versions/01900000-0000-4000-8000-000000000004';

test.beforeEach(async ({ request }) => {
  expect((await request.post(`${mockOrigin}/__reset`)).ok()).toBeTruthy();
});

test.describe('German device language', () => {
  test.use({ locale: 'de-DE' });

  test('unavailable translation is explained on focus in the reader toolbar', async ({ page, request, baseURL }) => {
    await page.context().addCookies([{ name: 'ca_session', value: 'e2e-session-token', url: baseURL! }]);
    const settings = await request.put(`${mockOrigin}/api/identity/content-translation/admin`, {
      headers: { Authorization: 'Bearer e2e-session-token' },
      data: { provider: 'off' },
    });
    expect(settings.ok()).toBeTruthy();
    await page.goto(reader);
    const toolbar = page.getByRole('toolbar', { name: 'Leseoptionen' });
    const unavailable = toolbar.getByRole('button', { name: 'Die Inhaltsübersetzung ist derzeit nicht verfügbar.' });
    const hint = toolbar.getByRole('tooltip', { includeHidden: true });
    for (const width of [1025, 390]) {
      await page.setViewportSize({ width, height: 902 });
      await page.getByRole('heading', { level: 1 }).click();
      await expect(hint).toBeHidden();
      await expect(unavailable).toBeDisabled();
      await unavailable.focus();
      await expect(unavailable).toBeInViewport();
      await expect(hint).toBeInViewport({ ratio: 1 });
    }
  });

  test('translation requires login and can show the original', async ({ page }) => {
    await page.goto(reader);
    const toolbar = page.getByRole('toolbar', { name: 'Leseoptionen' });
    const login = toolbar.getByRole('link', { name: 'Melden Sie sich an, um diesen Inhalt zu übersetzen.' });
    await expect(login).toHaveText('');
    await expect(login).toHaveAttribute('href', '/login');
    await expect(page.getByRole('navigation', { name: 'Brotkrumennavigation' })).not.toContainText(await page.getByRole('heading', { level: 1 }).innerText());
    await expect(page.getByRole('contentinfo')).not.toContainText('Texte werden wie im Katalog veröffentlicht angezeigt');
    await login.click();
    await page.getByLabel('E-Mail').fill('local-viewer@example.local');
    await page.getByLabel('Passwort').fill('change-me');
    await page.getByRole('button', { name: 'Anmelden' }).click();
    await expect(page).toHaveURL(/\/$/);
    await page.goto(reader);
    await toolbar.getByRole('button', { name: 'Diesen Inhalt übersetzen' }).click();
    await expect(toolbar.getByRole('button', { name: 'Original anzeigen' })).toBeVisible();
    await expect(page.locator('.content-translation [lang="de"]').getByText(/\[de\]/).first()).toBeVisible();
    await page.getByRole('button', { name: 'Leseeinstellungen' }).click();
    await page.getByRole('combobox', { name: 'Detailgrad' }).selectOption({ label: 'Übersicht' });
    await page.keyboard.press('Escape');
    const articleToggle = page.locator('h2 button').first();
    await articleToggle.click();
    await expect(articleToggle).toHaveAttribute('aria-expanded', 'true');
    await toolbar.getByRole('button', { name: 'Original anzeigen' }).click();
    await expect(page.locator('.content-translation > div[lang="en"]')).toBeVisible();
    await expect(page.locator('.content-translation').getByText(/\[de\]/)).toHaveCount(0);
  });
});
