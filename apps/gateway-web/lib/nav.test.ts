import { describe, expect, it } from 'vitest';
import {
  avatarInitial,
  canManageDocuments,
  canReadDocuments,
  countryFromPath,
  isCurrentNavHref,
  isImportPage,
  menuSections,
  primaryNavLinks,
  versionIdFromPath,
  type NavUser,
} from './nav';

function hrefs(user: NavUser | null, apiDocsAvailable = false): string[] {
  return primaryNavLinks(user, apiDocsAvailable).map((link) => link.href);
}

function sectionIds(user: NavUser | null, apiDocsAvailable = false): string[] {
  return menuSections(user, apiDocsAvailable).map((section) => section.id);
}

function sectionHrefs(user: NavUser | null, id: string, apiDocsAvailable = false): string[] {
  return (menuSections(user, apiDocsAvailable).find((section) => section.id === id)?.links ?? []).map(
    (link) => link.href,
  );
}

describe('primaryNavLinks', () => {
  it('hides browse and search links when anonymous browsing is disabled', () => {
    expect(primaryNavLinks(null, false, false).map((link) => link.href)).toEqual(['/about']);
    expect(menuSections(null, false, 0, false).find((section) => section.id === 'primary')?.links.map((link) => link.href)).toEqual(['/about']);
    expect(primaryNavLinks({ email: 'viewer@example.local', roles: ['viewer'] }, false, false).map((link) => link.href)).toContain('/search');
  });
  it('shows public destinations without login for anonymous visitors', () => {
    expect(hrefs(null)).toEqual(['/', '/search', '/about']);
    expect(hrefs(null).includes('/editor')).toBe(false);
    expect(hrefs(null, true).includes('/api-docs')).toBe(false);
  });

  it('keeps public links and omits Editor for a signed-in viewer', () => {
    expect(hrefs({ email: 'viewer@example.local', roles: ['viewer'] })).toEqual(['/', '/search', '/about']);
  });

  it('shows Editor, Imports, and Documents for editor, reviewer, and publisher', () => {
    for (const role of ['editor', 'reviewer', 'publisher']) {
      expect(hrefs({ email: `${role}@example.local`, roles: [role] })).toEqual(['/', '/search', '/about', '/editor', '/import', '/documents']);
    }
  });

  it('shows editorial destinations, Admin, and optional API docs for admin', () => {
    const admin = { email: 'admin@example.local', roles: ['admin'] };
    expect(hrefs(admin)).toEqual(['/', '/search', '/about', '/editor', '/import', '/documents', '/admin']);
    expect(hrefs(admin, true)).toEqual(['/', '/search', '/about', '/editor', '/import', '/documents', '/admin', '/api-docs']);
  });
});

describe('menuSections', () => {
  it('shows phone primary destinations and Log in for anonymous visitors', () => {
    expect(sectionIds(null)).toEqual(['primary', 'account']);
    expect(sectionHrefs(null, 'primary')).toEqual(['/', '/search', '/about']);
    expect(menuSections(null).find((section) => section.id === 'primary')?.phoneOnly).toBe(true);
    expect(sectionHrefs(null, 'account')).toEqual(['/login']);
  });

  it('shows identity, phone primary, and Account for a viewer', () => {
    const viewer = { email: 'viewer@example.local', roles: ['viewer'] };
    expect(sectionIds(viewer)).toEqual(['identity', 'primary', 'account']);
    expect(menuSections(viewer)[0]?.identity).toEqual({ email: viewer.email, roles: viewer.roles });
    expect(sectionHrefs(viewer, 'account')).toEqual(['/account', '/account#mcp-keys']);
    expect(sectionHrefs(viewer, 'editorial')).toEqual([]);
  });

  it('shows own work but no review queue for an editor without review permission', () => {
    const editor = { email: 'editor@example.local', roles: ['editor'] };
    expect(sectionIds(editor)).toEqual(['identity', 'primary', 'editorial', 'account']);
    expect(sectionHrefs(editor, 'editorial')).toEqual([
      '/editor?mine=1',
      '/editor/amendments',
      '/editor/history',
    ]);
  });

  it('shows Review queue and Amending laws for a reviewer', () => {
    const reviewer = { email: 'reviewer@example.local', roles: ['reviewer'] };
    expect(sectionHrefs(reviewer, 'editorial')).toEqual(['/editor?status=reviewing', '/editor/amendments', '/editor/history']);
  });

  it('shows Ready to publish and Amending laws for a publisher', () => {
    const publisher = { email: 'publisher@example.local', roles: ['publisher'] };
    expect(sectionHrefs(publisher, 'editorial')).toEqual(['/editor?status=approved', '/editor/amendments', '/editor/history']);
  });

  it('unions editorial destinations for combined roles', () => {
    const combined = {
      email: 'combined@example.local',
      roles: ['editor', 'reviewer', 'publisher'],
    };
    expect(sectionHrefs(combined, 'editorial')).toEqual([
      '/editor?mine=1',
      '/editor?status=reviewing',
      '/editor?status=approved',
      '/editor/amendments',
      '/editor/history',
    ]);
  });

  it('shows editorial, admin, and API docs for admin', () => {
    const admin = { email: 'admin@example.local', roles: ['admin'] };
    expect(sectionIds(admin, true)).toEqual(['identity', 'primary', 'editorial', 'admin', 'account']);
    expect(sectionHrefs(admin, 'editorial', true)).toEqual([
      '/editor?mine=1',
      '/editor?status=reviewing',
      '/editor?status=approved',
      '/editor/amendments',
      '/editor/history',
    ]);
    expect(sectionHrefs(admin, 'admin', true)).toEqual([
      '/admin/users',
      '/admin/service-tokens',
      '/admin/settings',
      '/admin/anonymous-browsing',
      '/admin/constitutions',
      '/admin/legal/impressum',
      '/api-docs',
    ]);
    expect(sectionHrefs(admin, 'primary', true)).toEqual(['/', '/search', '/about', '/editor', '/import', '/documents', '/admin']);
  });
});

describe('isCurrentNavHref', () => {
  it('keeps Imports current throughout setup, package and individual review', () => {
    const destinations = [
      ['/import', ''],
      ['/import/setup/proposal', ''],
      ['/import/packages/package', 'item=version'],
      ['/import/jobs/job', ''],
      ['/admin/import/setup/proposal', ''],
      ['/admin/import/packages/package', 'item=version'],
      ['/admin/migrations/package', ''],
      ['/editor', 'importJobId=job'],
    ];
    for (const [pathname, query] of destinations) {
      expect(isImportPage(pathname, query)).toBe(true);
      expect(isCurrentNavHref(pathname, '/import', query)).toBe(true);
      expect(isCurrentNavHref(pathname, '/editor', query)).toBe(false);
      expect(isCurrentNavHref(pathname, '/admin', query)).toBe(false);
      expect(isCurrentNavHref(pathname, '/editor?status=reviewing', query)).toBe(false);
    }
    for (const [pathname, query] of [['/editor', 'sessionId=session'], ['/editor', 'importJobId='], ['/admin/constitutions', ''], ['/admin/imported', '']]) {
      expect(isCurrentNavHref(pathname, '/import', query)).toBe(false);
    }
  });

  it('marks only the countries home as current for /', () => {
    expect(isCurrentNavHref('/', '/')).toBe(true);
    expect(isCurrentNavHref('/search', '/')).toBe(false);
  });

  it('marks nested editor routes as current', () => {
    expect(isCurrentNavHref('/editor', '/editor')).toBe(true);
    expect(isCurrentNavHref('/editor/amendments', '/editor/amendments')).toBe(true);
    expect(isCurrentNavHref('/login', '/editor')).toBe(false);
  });

  it('distinguishes own work, review, and publish queues', () => {
    expect(isCurrentNavHref('/editor', '/editor?mine=1')).toBe(true);
    expect(isCurrentNavHref('/editor', '/editor?mine=1', 'status=reviewing')).toBe(false);
    expect(isCurrentNavHref('/editor', '/editor?status=reviewing', 'status=reviewing')).toBe(true);
    expect(isCurrentNavHref('/editor', '/editor?status=approved', 'status=reviewing')).toBe(false);
    expect(isCurrentNavHref('/editor/documents', '/editor?mine=1')).toBe(false);
    expect(isCurrentNavHref('/editor', '/editor?mine=1', 'sessionId=example')).toBe(false);
  });
});

describe('versionIdFromPath', () => {
  it('reads a version UUID from reader and article paths', () => {
    const id = '01900000-0000-4000-8000-000000000004';
    expect(versionIdFromPath(`/countries/DE/versions/${id}`)).toBe(id);
    expect(versionIdFromPath(`/countries/DE/versions/${id}/articles/01900000-0000-4000-8000-000000000201`)).toBe(id);
    expect(versionIdFromPath('/search')).toBeUndefined();
  });
});

describe('countryFromPath', () => {
  it('reads an ISO code from country, version, and article paths', () => {
    expect(countryFromPath('/countries/DE')).toBe('DE');
    expect(countryFromPath('/countries/de/versions/01900000-0000-4000-8000-000000000004')).toBe('DE');
    expect(countryFromPath('/search')).toBeUndefined();
    expect(countryFromPath('/countries')).toBeUndefined();
  });
});

describe('avatarInitial', () => {
  it('uses the first character of the email', () => {
    expect(avatarInitial('local-editor@example.local')).toBe('L');
    expect(avatarInitial('')).toBe('?');
  });
});


describe('document capabilities', () => {
  it('gives editors and admins management and editorial staff read access', () => {
    for (const role of ['editor', 'admin']) {
      expect(canReadDocuments([role])).toBe(true);
      expect(canManageDocuments([role])).toBe(true);
    }
    for (const role of ['reviewer', 'publisher']) {
      expect(canReadDocuments([role])).toBe(true);
      expect(canManageDocuments([role])).toBe(false);
      expect(sectionHrefs({email: role, roles: [role]}, 'primary')).toContain('/documents');
    }
    for (const roles of [[], ['viewer'], ['unknown']]) {
      expect(canReadDocuments(roles)).toBe(false);
      expect(canManageDocuments(roles)).toBe(false);
    }
    expect(canManageDocuments(['publisher', 'editor'])).toBe(true);
    expect(hrefs({ email: 'combined', roles: ['editor', 'reviewer', 'publisher'] }).filter(href => href === '/documents')).toHaveLength(1);
  });
});
