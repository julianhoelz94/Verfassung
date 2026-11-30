import { expect, test, type Page } from './fixtures/consent';
import { signInAdmin, startEditorSession, VERSION_2022 } from './helpers';

const mockOrigin = `http://127.0.0.1:${process.env.E2E_MOCK_PORT ?? 4010}`;

async function sessionDetails(page: Page) {
  const show = page.getByRole('button', { name: 'Show context', exact: true });
  if (await show.count()) await show.click();
  const summary = page.locator('summary').filter({ hasText: 'Session and publication' });
  if (await summary.count() && !(await summary.evaluate(element => element.parentElement!.hasAttribute('open')))) await summary.click();
}

test.beforeEach(async ({ request }) => {
  expect((await request.post(`${mockOrigin}/__reset`)).ok()).toBeTruthy();
});

test('administrator manages a user and its access lifecycle', async ({ page, request }) => {
  await request.post(`${mockOrigin}/__usability_content`);
  await signInAdmin(page);
  await page.goto('/admin/users');
  await page.getByRole('button', { name: 'Invite person', exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('textbox', { name: 'Email', exact: true }).fill('new-editor@example.local');
  await dialog.getByRole('checkbox', { name: 'Reader', exact: true }).uncheck();
  await dialog.getByRole('checkbox', { name: 'Editor', exact: true }).check();
  await dialog.getByRole('checkbox', { name: 'Reviewer', exact: true }).check();
  await dialog.getByRole('button', { name: 'Send invite' }).click();
  await expect(dialog.getByText('E2E-INVITE-ADMIN')).toBeVisible();

  await page.keyboard.press('Escape');
  await page.reload();
  const user = page.getByRole('listitem').filter({ hasText: 'new-editor@example.local' });
  await expect(user).toContainText('Editor');
  await expect(user).toContainText('Reviewer');
  await user.getByRole('button', { name: 'Manage', exact: true }).click();
  await expect(dialog.getByText('Invited', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');

  const filter = page.getByRole('searchbox', { name: 'Search users' });
  await filter.fill('long.editorial.account.0@');
  const account = page.getByRole('listitem').filter({ hasText: 'long.editorial.account.0@' });
  await account.getByRole('button', { name: 'Manage', exact: true }).click();
  await dialog.getByText('Edit roles', { exact: true }).click();
  await dialog.getByRole('checkbox', { name: 'Publisher' }).uncheck();
  await dialog.getByRole('button', { name: 'Update roles' }).click();
  await expect(dialog).toBeHidden();
  await expect(account).not.toContainText('Publisher');
  await expect(filter).toHaveValue('long.editorial.account.0@');
  await page.reload();
  await account.getByRole('button', { name: 'Manage', exact: true }).click();
  await dialog.getByRole('button', { name: 'Issue reset token' }).click();
  await expect(dialog.getByText('E2E-RESET-ADMIN')).toBeVisible();
  await dialog.getByRole('button', { name: 'Disable', exact: true }).click();
  await dialog.getByRole('button', { name: 'Confirm disable', exact: true }).click();
  await expect(dialog).toBeHidden();
  await page.reload();
  await account.getByRole('button', { name: 'Manage', exact: true }).click();
  await expect(dialog.getByText('Disabled', { exact: true })).toBeVisible();
  await dialog.getByRole('button', { name: 'Activate', exact: true }).click();
  await expect(dialog).toBeHidden();
  await account.getByRole('button', { name: 'Manage', exact: true }).click();
  await expect(dialog.getByText('Active', { exact: true })).toBeVisible();
});

test('administrator creates, rotates and revokes a service token', async ({ page }) => {
  await signInAdmin(page);
  await page.goto('/admin/service-tokens');
  await page.getByRole('button', { name: 'Create token', exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill('CI integration');
  await dialog.getByLabel('Scopes (comma-separated)').fill('catalog:write');
  // Hold the actual server action long enough to try closing the one-time reveal.
  const pattern = '**/admin/service-tokens*';
  let release!: () => void;
  const hold = new Promise<void>(resolve => { release = resolve; });
  await page.route(pattern, async route => {
    if (route.request().method() === 'POST') await hold;
    await route.continue();
  });
  const posted = page.waitForRequest(request => request.method() === 'POST' && new URL(request.url()).pathname === '/admin/service-tokens');
  const submit = dialog.getByRole('button', { name: 'Issue token' }).click();
  try {
    await posted;
    await expect(dialog.getByRole('button', { name: 'Close', exact: true })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeVisible();
  } finally { release(); }
  await submit;
  await page.unroute(pattern);
  await expect(dialog.getByText('E2E-SERVICE-TOKEN')).toBeVisible();

  await page.keyboard.press('Escape');
  await page.reload();
  const token = page.getByRole('listitem').filter({ hasText: 'CI integration' });
  const manage = token.getByRole('button', { name: 'Manage', exact: true });
  await expect(token).toContainText('catalog:write');
  await manage.click();
  await expect(dialog.getByText('E2E-SERVICE-TOKEN')).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Rotate' }).click();
  await expect(dialog.getByText('E2E-ROTATED-TOKEN')).toBeVisible();
  await page.reload();
  await expect(dialog.getByText('E2E-ROTATED-TOKEN')).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Revoke', exact: true }).click();
  await dialog.getByRole('button', { name: 'Confirm revocation', exact: true }).click();
  await expect(dialog).toBeHidden();
  await manage.click();
  await expect(dialog).toContainText('Revoked');
  await expect(dialog.getByRole('button', { name: 'Rotate' })).toHaveCount(0);
});

test('administrator stages constitution JSON for review without publishing it', async ({ page }, testInfo) => {
  await signInAdmin(page);
  await page.goto('/import?mode=existing');
  await page.locator('#upload summary').click();
  await page.getByLabel('Import JSON').fill(JSON.stringify({
    isoCode: 'US',
    countryName: 'United States',
    constitutionSlug: 'constitution',
    constitutionTitle: 'Constitution',
    versionLabel: '1789',
    sourceUrl: 'https://example.org/atlas-e2e/us-1789',
    articles: [{ articleNumber: '1', title: 'Legislative power', body: 'All legislative powers.' }],
  }));
  await page.getByRole('button', { name: 'Stage for review' }).click();
  await expect(page.getByRole('heading', { name: 'Review import' })).toBeVisible();
  await expect(page.locator('.import-workflow').getByRole('status')).toContainText('Draft preparation required');
  await expect(page.getByRole('link', { name: 'Open the published version' })).toHaveCount(0);
  await page.goto('/editor?status=reviewing');
  const item = page.locator('.editor-session-list li').filter({ hasText: '1789' });
  await item.getByRole('link', { name: 'Review', exact: true }).click();
  await expect(page).toHaveURL(/\/import\/jobs\//);
  await page.getByRole('button', { name: 'Prepare unpublished draft' }).click();
  await expect(page.getByRole('heading', { name: 'Prepared draft as readers will see it' })).toBeVisible();
  await page.getByRole('tab', { name: 'Review', exact: true }).click();
  await page.getByLabel('Review reason').fill('Checked my imported text against the original source.');
  await page.getByRole('button', { name: 'Approve prepared draft' }).click();
  await expect(page.getByRole('heading', { name: 'Approved – publication pending' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Publication', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Approve prepared draft' })).toHaveCount(0);
  const viewport = page.viewportSize();
  for (const width of [390, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    const status = page.getByRole('heading', { name: 'Approved – publication pending' });
    expect((await status.boundingBox())!.y).toBeLessThan(900);
    expect(await status.evaluate(element => parseFloat(getComputedStyle(element).fontSize))).toBeGreaterThanOrEqual(20);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
    const path = testInfo.outputPath(`import-approved-${width}.png`);
    await page.screenshot({ path, fullPage: true });
    await testInfo.attach(`import-approved-${width}`, { path, contentType: 'image/png' });
  }
  if (viewport) await page.setViewportSize(viewport);
  await expect(page.getByRole('button', { name: 'Publish approved version' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('button', { name: 'Publish approved version' })).toBeVisible();
  await page.goto('/editor?status=approved');
  await page.locator('.editor-session-list li').filter({ hasText: '1789' }).getByRole('link', { name: 'Open publication review', exact: true }).click();
  await page.request.post(`${mockOrigin}/__import_publication_error`, { data: { code: 'publication_credentials_invalid' } });
  await page.getByRole('button', { name: 'Publish approved version' }).click();
  await expect(page.locator('.import-workflow').getByRole('alert')).toContainText('internal publication credential is invalid');
  await expect(page.getByRole('heading', { name: 'Approved – publication pending' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Approve prepared draft' })).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Approved – publication pending' })).toBeVisible();
  await page.request.post(`${mockOrigin}/__import_publication_error`, { data: { code: null } });
  await page.getByRole('button', { name: 'Publish approved version' }).click();
  await expect(page.getByRole('link', { name: 'Open the published version' })).toBeVisible();
  await expect(page.locator('.import-workflow').getByRole('status')).toContainText('Published');
  await expect(page.getByRole('button', { name: 'Publish approved version' })).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('link', { name: 'Open the published version' })).toBeVisible();
});

test('administrator creates a constitution and changes its outline settings', async ({ page }) => {
  await signInAdmin(page);
  await page.goto('/admin/constitutions');
  await page.getByLabel('Country').selectOption('DE');
  await page.getByLabel('Constitution title').fill('Test Constitution');
  await page.getByRole('button', { name: 'Continue to structure' }).click();
  await page.getByRole('button', { name: 'Use this template', exact: true }).click();
  await page.getByRole('navigation', { name: 'Levels', exact: true }).getByRole('button', { name: 'Paragraph Structural level', exact: true }).first().click();
  await page.getByRole('textbox', { name: 'Reader-facing name', exact: true }).fill('Clause');
  await page.getByRole('button', { name: 'Continue to review' }).click();
  await expect(page.getByRole('heading', { name: 'Review before creating' })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await page.getByRole('button', { name: 'Create constitution' }).click();
  await expect(page).toHaveURL(/\/admin\/constitutions\/[^/?]+$/, { timeout: 30000 });
  await expect(page.getByRole('heading', { name: 'Test Constitution' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Import the first version' })).toBeVisible();
  await page.getByRole('button', { name: 'Show overview', exact: true }).click();
  await page.getByRole('navigation', { name: 'Levels', exact: true }).getByRole('button', { name: 'Clause Structural level', exact: true }).first().click();
  await expect(page.getByRole('textbox', { name: 'Reader-facing name', exact: true })).toHaveValue('Clause');
  await page.getByLabel('How this layer is shown').selectOption('concatenated');
  await page.getByRole('tab', { name: 'Review', exact: true }).first().click();
  await page.getByRole('button', { name: 'Preview change impact' }).click();
  await expect(page.getByRole('heading', { name: 'Safe to save' })).toBeVisible();
  await page.getByRole('button', { name: 'Save outline' }).click();
  await expect(page).toHaveURL(/saved=1/, { timeout: 30000 });
  await expect(page.getByText('Settings saved. Historical versions retain their structural settings.')).toBeVisible();
  await page.getByRole('button', { name: 'Show overview', exact: true }).click();
  await page.getByRole('navigation', { name: 'Levels', exact: true }).getByRole('button', { name: 'Clause Structural level', exact: true }).first().click();
  await expect(page.getByLabel('How this layer is shown')).toHaveValue('concatenated');
});

test('constitution preview explains units and shows running sentences throughout creation', async ({ page, browser }, testInfo) => {
  await page.setViewportSize({ width: 1440, height: 1050 });
  await signInAdmin(page);
  await page.goto('/admin/constitutions');
  await page.getByLabel('Country').selectOption('DE');
  await page.getByLabel('Constitution title').fill('Example Constitution');
  await page.screenshot({ path: testInfo.outputPath('01-basics.png') });
  await page.getByRole('button', { name: 'Continue to structure' }).click();
  const preview = page.getByRole('region', { name: 'Reader preview', exact: true }).filter({ visible: true });
  await expect(preview.getByRole('heading', { name: 'Structure map' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Use this template', exact: true }).click();
  await page.getByRole('navigation', { name: 'Levels', exact: true }).getByRole('button', { name: 'Article Structural level', exact: true }).first().click();
  await page.getByRole('region', { name: 'Article Structure', exact: true }).getByRole('button', { name: 'Editing', exact: true }).click();
  await page.getByLabel('Allow text alongside child units').check();
  const sentences = preview.locator('.constitution-concat').first().locator('[data-preview-kind="sentence"]');
  await expect(sentences).toHaveCount(2);
  await expect(preview.locator('.constitution-concat').first()).toHaveText('Everyone has the right to equal protection. The law shall protect these rights.');
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.mouse.move(0, 0);
  await page.screenshot({ path: testInfo.outputPath('02-structure.png') });
  await page.screenshot({ path: testInfo.outputPath('02-structure-full.png'), fullPage: true });
  const sentence = sentences.first();
  await sentence.hover();
  await expect(preview.getByRole('tooltip')).toHaveCount(1);
  await expect(preview.getByRole('tooltip')).toContainText('Text leaf · No child units');
  await expect(preview.getByRole('tooltip')).toContainText('running text, joined with adjacent sibling units');
  await page.screenshot({ path: testInfo.outputPath('03-sentence-annotation.png') });
  await page.keyboard.press('Escape');
  await expect(preview.getByRole('tooltip')).toHaveCount(0);
  await sentence.focus();
  await expect(preview.getByRole('tooltip')).toContainText('Text leaf · No child units');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Continue to review' }).click();
  await expect(page.getByRole('heading', { name: 'Review before creating' })).toBeVisible();
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.mouse.move(0, 0);
  await page.screenshot({ path: testInfo.outputPath('04-review.png'), fullPage: true });

  const mobile = await browser.newContext({ storageState: await page.context().storageState(), hasTouch: true, viewport: { width: 320, height: 844 } });
  try {
    const phone = await mobile.newPage();
    await phone.goto(`${new URL(page.url()).origin}/admin/constitutions`);
    await phone.getByLabel('Constitution title').fill('Mobile Constitution');
    await phone.getByRole('button', { name: 'Continue to structure' }).click();
    await phone.getByRole('button', { name: 'Use this template', exact: true }).click();
    await phone.getByRole('tab', { name: 'Structure', exact: true }).click();
    const phonePreview = phone.getByRole('region', { name: 'Reader preview', exact: true }).filter({ visible: true });
    // Tap actual text rather than the bounding box of a wrapped inline sentence.
    await phonePreview.locator('[data-preview-kind="sentence"]').first().scrollIntoViewIfNeeded();
    const point = await phonePreview.locator('[data-preview-kind="sentence"]').first().evaluate(element => {
      const text = document.createTreeWalker(element, NodeFilter.SHOW_TEXT).nextNode()!;
      const range = document.createRange(); range.setStart(text, 0); range.setEnd(text, Math.min(6, text.textContent!.length));
      const rect = range.getBoundingClientRect(); return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
    });
    await phone.touchscreen.tap(point.x, point.y);
    await expect(phonePreview.getByRole('tooltip')).toContainText('Text leaf · No child units');
    const box = await phonePreview.getByRole('tooltip').boundingBox();
    expect(box?.x).toBeGreaterThanOrEqual(0);
    expect(box!.x + box!.width).toBeLessThanOrEqual(320);
    expect(await phone.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
    await phone.screenshot({ path: testInfo.outputPath('05-mobile-annotation.png') });
  } finally { await mobile.close(); }
});

test('guided creation exposes a manual catalog slug when a title cannot generate one', async ({ page }) => {
  await signInAdmin(page);
  await page.goto('/admin/constitutions');
  await page.getByLabel('Constitution title').fill('日本国憲法');
  await expect(page.getByText('Enter a catalog slug using Latin letters and numbers to continue.')).toBeVisible();
  await page.getByRole('textbox', { name: 'Catalog slug' }).fill('japan-constitution');
  await page.getByRole('button', { name: 'Continue to structure' }).click();
  await page.getByRole('button', { name: 'Use this template', exact: true }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('textbox', { name: 'Reader-facing name', exact: true })).toHaveCount(1);
});

test('guided creation sends an expired administrator session to login', async ({ page }) => {
  await signInAdmin(page);
  await page.goto('/admin/constitutions');
  await page.getByLabel('Constitution title').fill('Expired Session Example');
  await page.getByRole('button', { name: 'Continue to structure' }).click();
  await page.getByRole('button', { name: 'Continue to review' }).click();
  await page.context().clearCookies();
  await page.getByRole('button', { name: 'Create constitution' }).click();
  await expect(page).toHaveURL(/\/login$/);
});

test('administrator can carry an editorial correction through every role action', async ({ page }, info) => {
  await signInAdmin(page);
  await startEditorSession(page, VERSION_2022, 'editorial_correction');
  await expect(page.getByRole('button', { name: 'Choose existing document' })).toBeVisible();
  await page.getByLabel('Article text').fill('Administrator correction.');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await sessionDetails(page);
  await page.getByLabel('What was corrected in this transcription?').fill('Administrator fixed the transcription.');
  await page.getByRole('button', { name: 'Save comment' }).click();
  await page.getByRole('button', { name: 'Submit for review' }).click();
  await page.getByRole('button', { name: 'Approve review' }).click();
  await sessionDetails(page);
  await page.getByRole('button', { name: 'Publish transcription' }).click();
  await expect(page.getByText(/Published as version/)).toBeVisible();
  await page.setViewportSize({ width: 1025, height: 902 });
  await page.request.put(`${mockOrigin}/api/identity/me/language`, {
    headers: { Authorization: 'Bearer e2e-session-token' }, data: { languagePreference: 'de' },
  });
  await page.reload();
  await expect(page.getByRole('link', { name: 'Veröffentlichte Fassung öffnen' })).toHaveCount(1);
  await expect(page.getByText('Ausgangsversion: 2022')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Vorhandenes Dokument auswählen' })).toHaveCount(0);
  await expect(page.locator('.alert-success, .status-steps')).toHaveCount(0);
  const brand = await page.locator('.brand-name').boundingBox();
  const firstLink = await page.locator('.nav-primary a').first().boundingBox();
  expect(brand!.x + brand!.width).toBeLessThanOrEqual(firstLink!.x);
  const nav = page.locator('[data-work-collection-menu]').getByRole('button', { name: /Artikelnavigation/ });
  await nav.click();
  await expect(nav).toHaveAttribute('aria-expanded', 'true');
  await nav.click();
  await page.screenshot({ path: info.outputPath('published-editor-de-1025.png') });
});

test('outline mixed-content preview follows permissions on desktop and mobile', async ({ page }, testInfo) => {
  await signInAdmin(page);
  await page.goto('/admin/constitutions/01900000-0000-4000-8000-000000000002');
  const preview = page.getByRole('region', { name: 'Reader preview', exact: true }).filter({ visible: true });
  await expect(preview.getByRole('heading', { name: 'Structure map' })).toHaveCount(0);
  await expect(preview.getByRole('heading', { name: 'Reader preview' })).toBeVisible();
  await page.getByRole('region', { name: 'Article Structure', exact: true }).getByRole('button', { name: 'Editing', exact: true }).click();
  const permission = page.getByLabel('Allow text alongside child units');
  await permission.check();
  await expect(preview.locator('[data-preview-kind="article"] > .node-tree > p').first()).toHaveText('The following rights are protected.');
  await expect(preview.getByText('The following rights are protected.', { exact: true }).first()).toBeVisible();
  await expect(preview.getByText('These rights apply to everyone.', { exact: true }).first()).toBeVisible();
  await expect(preview.getByText('The law shall uphold these guarantees.', { exact: true }).first()).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath('outline-desktop.png'), fullPage: true });
  await permission.uncheck();
  await expect(preview.locator('[data-preview-kind="article"] > .node-tree > p')).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('tab', { name: 'Structure', exact: true }).click();
  await expect(preview).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await page.screenshot({ path: testInfo.outputPath('outline-mobile.png'), fullPage: true });
});

test('administrator can find both legal pages and switch their language', async ({ page }) => {
  await signInAdmin(page);
  await page.goto('/admin');
  await page.getByRole('navigation', { name: 'Administration sections' }).getByRole('link', { name: 'Legal pages', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Edit imprint' })).toBeVisible();
  await page.getByRole('navigation', { name: 'Legal pages', exact: true }).getByRole('link', { name: 'Privacy notice', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Edit privacy notice' })).toBeVisible();
  await page.getByRole('link', { name: 'English version', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/legal\/datenschutz_en$/);
  await expect(page.getByRole('navigation', { name: 'Legal pages', exact: true }).getByRole('link', { name: 'Imprint', exact: true })).toHaveAttribute('href', '/admin/legal/impressum_en');
  await page.getByRole('navigation', { name: 'Legal pages', exact: true }).getByRole('link', { name: 'Imprint', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/legal\/impressum_en$/);
  await page.getByRole('link', { name: 'German version', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/legal\/impressum$/);
});

test('administrator previews a structure proposal uploaded as a JSON file', async ({ page, request }) => {
  expect((await request.post(`${mockOrigin}/__sprint59_content`)).ok()).toBeTruthy();
  await signInAdmin(page);
  await page.goto('/import?mode=new');
  await expect(page.getByLabel('Setup proposal JSON')).toBeHidden();
  await page.locator('#proposalFile').setInputFiles({
    name: 'structure.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify({
      isoCode: 'DE', countryName: 'Germany', constitutionSlug: 'uploaded-proposal', constitutionTitle: 'Uploaded structure proposal',
      languageCode: 'en', sourceUrl: 'https://example.org/source', outline: { kinds: [] }, sampleRoots: [],
    })),
  });
  await page.getByRole('button', { name: 'Preview proposed structure' }).click();
  await expect(page).toHaveURL(/\/import\/setup\/[^/?]+$/);
  await page.getByRole('tab', { name: 'Details', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Identity and ownership' })).toBeVisible();
  await expect(page.locator('#structure-panel-identity dl').getByText('Germany (DE)', { exact: true })).toBeVisible();
  await expect(page.locator('#structure-panel-identity dl').getByText('Uploaded structure proposal', { exact: true })).toBeVisible();
});

test('administrator saves grouped registration and mail settings', async ({ page, request }) => {
  expect((await request.post(`${mockOrigin}/__sprint59_content`)).ok()).toBeTruthy();
  await signInAdmin(page);
  await page.goto('/admin/settings');
  await page.locator('#smtpHost').fill('smtp.example.local');
  await page.getByRole('checkbox', { name: 'Allow people to register themselves' }).uncheck();
  await page.getByRole('button', { name: 'Save registration and mail settings' }).click();
  await expect(page.getByText('Settings saved.', { exact: true })).toBeVisible();
  await page.reload();
  await expect(page.locator('#smtpHost')).toHaveValue('smtp.example.local');
  await expect(page.getByRole('checkbox', { name: 'Allow people to register themselves' })).not.toBeChecked();
});
