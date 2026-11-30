import type { APIRequestContext } from '@playwright/test';

// Visit the catalog in response order and stop requesting countries when a journey finds a match.
export async function* publishedVersions(request: APIRequestContext) {
  const countries = await (await request.get('/api/catalog/countries')).json();
  for (const summary of countries) {
    const country = await (await request.get(`/api/catalog/countries/${summary.isoCode}`)).json();
    for (const constitution of country.constitutions ?? []) {
      for (const version of constitution.versions ?? []) {
        const versionId = version.currentVersionId ?? version.id;
        if (versionId) yield { countryIso: summary.isoCode as string, versionId: versionId as string };
      }
    }
  }
}

export async function firstPlainArticle(request: APIRequestContext, versionId: string) {
  const response = await request.get(`/api/content/versions/${versionId}/articles?includeBody=true`);
  if (response.ok()) {
    return (await response.json()).find((article: { children?: unknown[] }) => !article.children?.length);
  }
}
