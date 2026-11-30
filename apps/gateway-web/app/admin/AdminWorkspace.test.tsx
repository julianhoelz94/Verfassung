import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, expect, it, vi } from 'vitest';
import { isAdminWorkspacePath } from '../../lib/admin-sections';
import { requireAdminPage } from '../../lib/admin';
import { TranslationProvider } from '../components/TranslationProvider';
import { AdminWorkspace } from './AdminWorkspace';
import AdminIndexPage from './page';

const push = vi.hoisted(() => vi.fn());
vi.mock('next/navigation', () => ({ useRouter: () => ({ push }), usePathname: () => '/admin' }));
vi.mock('../../lib/admin', () => ({ requireAdminPage: vi.fn() }));

const pages = [
  ['overview', '/admin', 'Overview', 'Übersicht'],
  ['users', '/admin/users', 'User accounts', 'Benutzerkonten'],
  ['tokens', '/admin/service-tokens', 'Service tokens', 'Dienst-Tokens'],
  ['settings', '/admin/settings', 'Site settings', 'Website-Einstellungen'],
  ['legal', '/admin/legal/impressum', 'Legal pages', 'Rechtliche Seiten'],
  ['access', '/admin/anonymous-browsing', 'Anonymous access', 'Anonymer Zugriff'],
] as const;

function markup(element: ReactNode) {
  return new DOMParser().parseFromString(renderToStaticMarkup(element), 'text/html');
}

beforeEach(() => vi.clearAllMocks());

it.each(pages)('renders the same heading and the active %s section in both languages', (section, path, english, german) => {
  for (const locale of ['en', 'de'] as const) {
    const document = markup(
      <TranslationProvider locale={locale}>
        <AdminWorkspace section={section} action={<button>Action</button>} userCount={section === 'users' ? 2 : undefined}>
          <p>Content</p>
        </AdminWorkspace>
      </TranslationProvider>,
    );
    const main = document.querySelector('main')!;
    const nav = main.querySelector('nav')!;
    const heading = main.querySelector('h2')!;
    expect(main.querySelectorAll('h1')).toHaveLength(1);
    expect(main.querySelector('h1')?.textContent).toBe('Administration');
    expect(main.querySelector('header p')?.textContent).toBe(locale === 'de' ? 'Menschen, Zugänge und die Website verwalten.' : 'Manage people, access and the website.');
    expect(heading.textContent).toBe(locale === 'de' ? german : english);
    expect(nav.compareDocumentPosition(heading) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(nav.querySelectorAll('a')).toHaveLength(6);
    expect(nav.querySelectorAll('[aria-current="page"]')).toHaveLength(1);
    expect(nav.querySelector('[aria-current]')?.getAttribute('href')).toBe(path);
    expect(nav.querySelector<HTMLOptionElement>('option[selected]')?.value).toBe(path);
    expect(nav.querySelector('button')?.textContent).toBe('Action');
    expect(main.textContent?.includes(' · 2')).toBe(section === 'users');
    expect(isAdminWorkspacePath(path)).toBe(true);
  }
});

it('selects a real route from the compact menu', async () => {
  const host = document.createElement('div');
  const root = createRoot(host);
  try {
    await act(async () => root.render(<AdminWorkspace section="overview"><div /></AdminWorkspace>));
    const select = host.querySelector('select')!;
    select.value = '/admin/anonymous-browsing';
    await act(async () => select.dispatchEvent(new Event('change', { bubbles: true })));
    expect(push).toHaveBeenCalledWith('/admin/anonymous-browsing');
  } finally {
    await act(async () => root.unmount());
  }
});

it('includes each legal document and excludes specialist workspaces', () => {
  for (const key of ['impressum', 'impressum_en', 'datenschutz', 'datenschutz_en']) {
    expect(isAdminWorkspacePath('/admin/legal/' + key)).toBe(true);
  }
  for (const path of ['/import', '/admin/constitutions', '/admin/legal/other', '/admin/users/archive']) {
    expect(isAdminWorkspacePath(path)).toBe(false);
  }
});

it('offers real editorial workspaces and management links only after authorization', async () => {
  vi.mocked(requireAdminPage).mockResolvedValue(null);
  expect(markup(await AdminIndexPage()).querySelector('nav')).toBeNull();
  vi.mocked(requireAdminPage).mockResolvedValue({ id: 'admin', email: 'admin@example.org', roles: ['admin'] });
  const main = markup(await AdminIndexPage()).querySelector('main')!;
  expect([...main.querySelectorAll('li')].map(row => row.querySelector('a')?.getAttribute('href')).sort())
    .toEqual(pages.slice(1).map(([, path]) => path).sort());
  expect(main.querySelector('a[href="/import"]')).not.toBeNull();
  expect(main.querySelector('a[href="/admin/constitutions"]')).not.toBeNull();
});

it('keeps an edited form in place for both desktop links and compact navigation', async () => {
  const host = document.createElement('div');
  document.body.append(host);
  const root = createRoot(host);
  try {
    await act(async () => root.render(
      <AdminWorkspace section="legal"><form method="post"><textarea name="content" defaultValue="Original" /></form></AdminWorkspace>,
    ));
    const draft = host.querySelector('textarea')!;
    draft.value = 'Edited legal notice';
    await act(async () => draft.dispatchEvent(new Event('input', { bubbles: true })));
    const nav = host.querySelector('nav')!;
    const desktop = nav.querySelector<HTMLAnchorElement>('a[href="/admin/settings"]')!;
    expect(desktop.target).toBe('_blank');
    expect(desktop.rel).toBe('noopener');
    expect(document.getElementById(desktop.getAttribute('aria-describedby')!)?.textContent).toContain('new tab');
    const select = nav.querySelector('select')!;
    select.value = '/admin/users';
    await act(async () => select.dispatchEvent(new Event('change', { bubbles: true })));
    const open = Array.from(nav.querySelectorAll('a')).find(link => link.textContent?.includes('Open in new tab'));
    expect(open?.target).toBe('_blank');
    expect(open?.getAttribute('href')).toBe('/admin/users');
    expect(push).not.toHaveBeenCalled();
    expect(draft.value).toBe('Edited legal notice');

    draft.value = 'Original';
    await act(async () => draft.dispatchEvent(new Event('input', { bubbles: true })));
    expect(desktop.target).toBe('');
    expect(select.value).toBe('/admin/legal/impressum');
  } finally {
    await act(async () => root.unmount());
    host.remove();
  }
});
