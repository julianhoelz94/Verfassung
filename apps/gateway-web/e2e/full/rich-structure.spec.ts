import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, test } from '../fixtures/consent';

const ids = JSON.parse(readFileSync(join(__dirname, '..', 'fixtures', 'generated', '.runtime', 'prepopulate-ids.json'), 'utf8')) as { versions: Record<string, string> };
test.use({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });

test('mixed roots and rich entries survive API publication and read on a narrow screen', async ({ page, request }) => {
  const version = ids.versions['xc-2024'];
  const snapshot = await (await request.get(`/api/content/versions/${version}/content`)).json();
  expect(snapshot.roots.map((root: { kind: string }) => root.kind)).toEqual(['preamble', 'article', 'appendix']);
  const [preamble, article, appendix] = snapshot.roots;
  expect(appendix.title).toBeNull();
  expect(appendix.content[1].table.rows[2].cells[0].colSpan).toBe(2);
  expect(article.content[0].references.map((ref: { target: { type: string } }) => ref.target.type)).toEqual(['footnote', 'unit']);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`/countries/XC/versions/${version}/units/${preamble.occurrenceId}`);
  await expect(page.getByText('We establish this charter.')).toBeVisible();
  await page.goto(`/countries/XC/versions/${version}#${appendix.occurrenceId}`);
  await expect(page.getByRole('table', { name: 'Civic duties' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'Biennial' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'Applies nationally' })).toHaveAttribute('colspan', '2');
  await page.goto(`/countries/XC/versions/${version}/articles/${article.occurrenceId}`);
  await expect(page.locator('[data-reader-document]').getByRole('link', { name: 'Appendix A' })).toHaveAttribute('href', new RegExp(`/versions/${version}#${appendix.occurrenceId}`));
  await expect(page.getByRole('link', { name: 'Source', exact: true })).toHaveAttribute('href', 'https://example.org/atlas-e2e/revised-source');
  const marker = page.getByRole('button', { name: 'Show footnote 1', exact: true });
  const markerSize = await marker.boundingBox();
  expect(markerSize!.height).toBeLessThanOrEqual(28);
  const position = await page.evaluate(() => window.scrollY);
  await marker.click();
  expect(await page.evaluate(() => window.scrollY)).toBe(position);
  const drawer = page.getByRole('dialog', { name: 'Footnote 1', exact: true });
  await expect(drawer).toContainText('The revised source note.');
  await expect(drawer.getByRole('link', { name: 'Go to footnote', exact: true })).toHaveAttribute('href', /^#fn-/);
  await drawer.getByRole('link', { name: 'Go to footnote', exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`/versions/${version}/articles/${article.occurrenceId}#fn-`));
  await expect(page.getByRole('note').filter({ hasText: 'The revised source note.' })).toBeVisible();
});

test('rich table, note and reference changes appear in compare and search', async ({ page, request }) => {
  const from = ids.versions['xc-2020'];
  const to = ids.versions['xc-2024'];
  await page.goto(`/countries/XC/compare?from=${from}&to=${to}&all=1`);
  const before = page.getByRole('group', { name: /^2020 ·/ });
  const after = page.getByRole('group', { name: /^2024 ·/ });
  await expect(before.getByRole('table', { name: 'Civic duties' }).getByRole('cell', { name: 'Annual', exact: true })).toBeVisible();
  await expect(after.getByRole('table', { name: 'Civic duties' }).getByRole('cell', { name: 'Biennial', exact: true })).toBeVisible();
  await expect(page.getByRole('table', { name: 'Civic duties' })).toHaveCount(2);
  const search = await (await request.get(`/api/search/search?q=Biennial&country=XC&versionId=${to}`)).json();
  expect(search.total).toBe(1);
  await page.goto('/search');
  await page.getByLabel('Search words or a passage').fill('Biennial');
  await page.locator('main').getByRole('button', { name: 'Search', exact: true }).click();
  await expect(page.getByText('Biennial').first()).toBeVisible();
});

test('passage history shows the cited footnote and keeps an unchanged passage concise', async ({ page }) => {
  const reader = `/countries/XC/versions/${ids.versions['xc-2020']}`;
  await page.goto(reader);
  const passageLink = (text: string) => page.locator('[data-reader-document] li')
    .filter({ has: page.getByText(text, { exact: true }) })
    .getByRole('link', { name: 'History of this passage', exact: true });
  await passageLink('Every person has equal standing.').click();
  await expect(page.getByRole('heading', { name: '2020 → 2024' })).toBeVisible();
  const note = page.locator('section').filter({ has: page.getByRole('heading', { name: 'Footnote 1', exact: true }) }).last();
  await expect(note).toContainText('The original source note.');
  await expect(note).toContainText('The revised source note.');
  await expect(page.getByText('Biennial', { exact: true })).toHaveCount(0);
  await page.getByRole('link', { name: '← Back to viewer', exact: true }).click();
  await expect(page).toHaveURL(new RegExp(reader + '#unit-'));
  await passageLink('We establish this charter.').click();
  await expect(page.getByText('No changes were found in the published history of this passage.', { exact: true })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'History filters' })).toHaveCount(0);
  await expect(page.getByText('Compare legal versions', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Filter', exact: true })).toHaveCount(0);
  await expect(page.getByText(/^Last viewed ·/)).toHaveCount(0);
  await expect(page.getByRole('link', { name: /^← Back to/ })).toHaveCount(1);
});
