import type { ReactElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it, vi } from 'vitest';
import { getVersion } from '../lib/api';
import { getCuratedComparison, getStructuredSnapshot, listCuratedComparisons, listJurisdictions } from '../lib/migration-api';
import { original } from '../test/reader-fixtures';
import ComparisonsPage from './comparisons/page';
import ComparisonPage from './comparisons/[id]/page';
import JurisdictionsPage from './jurisdictions/page';
import AnnotationsPage from './versions/[versionId]/annotations/page';

vi.mock('../lib/migration-api', () => ({
  getCuratedComparison: vi.fn(), getStructuredSnapshot: vi.fn(), listCuratedComparisons: vi.fn(), listJurisdictions: vi.fn(),
}));
vi.mock('../lib/api', async load => ({
  ...await load<typeof import('../lib/api')>(), getVersion: vi.fn(), getReaderOutline: async () => null,
}));
vi.mock('../lib/session', () => ({ currentUser: async () => null }));

async function collection(page: Promise<ReactElement>) {
  const document = new DOMParser().parseFromString(renderToStaticMarkup(await page), 'text/html');
  const main = document.querySelector('main#main-content[data-template="collection"]');
  expect(main).not.toBeNull();
  return main!;
}

it('links from the collection to a published comparison and its pinned source', async () => {
  const item = { id: 'rights', title: 'Rights compared', state: 'published' as const, needsReview: false };
  vi.mocked(listCuratedComparisons).mockResolvedValue([item]);
  const index = await collection(ComparisonsPage());
  expect(index.querySelector('a[href="/comparisons/rights"]')?.textContent).toBe(item.title);

  vi.mocked(getCuratedComparison).mockResolvedValue({
    ...item, reviewReason: null, definition: {
      title: item.title, attribution: 'Constitutional archive', sourceUrl: 'https://archive.example/rights',
      sourceDocumentId: 'source', sourceDocumentRevision: 2,
      columns: [{ constitutionId: 'charter', versionId: original.id, label: 'Charter' }],
      topics: [{ title: 'Voting', passages: [], missingColumns: [0] }],
    },
  });
  vi.mocked(getStructuredSnapshot).mockResolvedValue(null);
  vi.mocked(getVersion).mockResolvedValue(null);
  const detail = await collection(ComparisonPage({ params: Promise.resolve({ id: item.id }), searchParams: Promise.resolve({}) }));
  expect(detail.querySelector('h1')?.textContent).toBe(item.title);
  expect(detail.querySelector('a[href="/documents/source?revision=2"]')).not.toBeNull();
});

it('keeps the retry action inside the jurisdiction collection when the catalog is unavailable', async () => {
  vi.mocked(listJurisdictions).mockRejectedValue(new Error('Catalog unavailable'));
  const index = await collection(JurisdictionsPage());
  expect(index.querySelector('[role="status"] a')?.getAttribute('href')).toBe('/jurisdictions');
});

it('returns readers from the annotations collection to the exact published version', async () => {
  vi.mocked(getVersion).mockResolvedValue({ ...original, publicationStatus: 'published', countryCode: 'XA', constitutionId: 'charter' });
  vi.mocked(getStructuredSnapshot).mockResolvedValue({ versionId: original.id, generation: 1, settingsRevisionId: null, roots: [] });
  const page = await collection(AnnotationsPage({ params: Promise.resolve({ versionId: original.id }) }));
  expect(page.querySelector('a')?.getAttribute('href')).toBe(`/countries/XA/versions/${original.id}`);
});
