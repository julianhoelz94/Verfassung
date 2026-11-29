import type { MetadataRoute } from 'next';
import { getCountry, listAllArticles, listCountries } from '../lib/api';
import { absoluteUrl } from '../lib/site-url';
import { publicVersions } from '../lib/reading';

export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  const entries: MetadataRoute.Sitemap = [{ url: absoluteUrl('/'), lastModified: new Date() }];

  let countries;
  try {
    countries = (await listCountries()) ?? [];
  } catch {
    return entries;
  }

  for (const country of countries) {
    entries.push({
      url: absoluteUrl(`/countries/${country.isoCode}`),
      lastModified: new Date(),
    });

    let detail;
    try {
      detail = await getCountry(country.isoCode);
    } catch {
      continue;
    }
    if (!detail) {
      continue;
    }

    for (const constitution of detail.constitutions) {
      for (const version of publicVersions(constitution.versions)) {
        entries.push({
          url: absoluteUrl(`/countries/${country.isoCode}/versions/${version.id}`),
          lastModified: new Date(),
        });

        await appendVersionArticles(entries, country.isoCode, version.id);
      }
    }
  }

  return entries;
}

async function appendVersionArticles(entries: MetadataRoute.Sitemap, isoCode: string, versionId: string) {
  let articles;
  try {
    articles = await listAllArticles(versionId, false);
  } catch {
    return;
  }

  for (const article of articles) {
    entries.push({
      url: absoluteUrl(
        `/countries/${isoCode}/versions/${versionId}/articles/${article.id}`,
      ),
      lastModified: new Date(),
    });
  }
}
