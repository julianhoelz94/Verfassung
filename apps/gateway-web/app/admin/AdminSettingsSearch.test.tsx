import { act } from 'react';
import { fireEvent, within } from '@testing-library/dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { change, click, mount } from '../../test/dom';
import { TranslationProvider } from '../components/TranslationProvider';
import { AdminSettingsSearch } from './AdminSettingsSearch';
import { adminSettingPath, findAdminSettings, settingAtFragment } from '../../lib/admin-settings-search';
import { focusAdminSetting } from './use-admin-setting-focus';
import { hasUnsavedAdminFields } from './admin-unsaved-fields';

const push = vi.hoisted(() => vi.fn());
vi.mock('next/navigation', () => ({ useRouter: () => ({ push }), usePathname: () => location.pathname }));

let view: Awaited<ReturnType<typeof mount>>;
beforeEach(() => {
  history.replaceState(null, '', '/admin/settings?returnTo=setup');
  push.mockClear();
});
afterEach(async () => { if (view) await view.close(); });

async function show() {
  view = await mount(<TranslationProvider locale="de"><AdminSettingsSearch id="search" />
    <main id="main-content"><form method="post"><input id="smtpHost" name="smtpHost" defaultValue="example.org" />
      <label><input id="smtpPort" name="smtpPort" disabled /></label></form></main></TranslationProvider>);
  return within(view.host).getByRole('combobox', { name: 'Einstellungen suchen' }) as HTMLInputElement;
}

async function press(input: HTMLElement, key: string) {
  await act(async () => { fireEvent.keyDown(input, { key }); });
}
async function submit(input: HTMLInputElement) {
  await act(async () => { fireEvent.submit(input.form!); });
}

it('finds bilingual labels, aliases and multiword queries, with local labels ranked first', () => {
  expect(findAdminSettings('   ', 'en')).toEqual([]);
  expect(findAdminSettings('smtP    HôST', 'en')[0].target).toBe('smtpHost');
  expect(findAdminSettings('uebersetzung google', 'de').map(result => result.target)).toContain('translationProvider');
  expect(findAdminSettings('registration', 'de')[0].target).toBe('selfRegistrationEnabled');
  const privacy = findAdminSettings('GDPR', 'de')[0];
  expect(adminSettingPath(privacy, '/admin/legal/impressum_en')).toBe('/admin/legal/datenschutz_en');
  expect(settingAtFragment('/admin/legal/impressum_en', '#legal-content')?.path).toBe('/admin/legal/impressum');
  expect(settingAtFragment('/admin/settings', '#legal-content')).toBeUndefined();
});

it('types without navigation, supports keyboard selection, and keeps same-page drafts and query state', async () => {
  const input = await show();
  const host = view.host.querySelector<HTMLInputElement>('#smtpHost')!;
  await change(host, 'draft.example.org');
  await act(async () => input.focus());
  await change(input, 'smtp');
  const matches = within(view.host).getAllByRole('option');
  expect(matches[0].textContent).toContain('SMTP-Host');
  expect(push).not.toHaveBeenCalled();
  const href = location.href;
  await press(input, 'ArrowUp');
  expect(input.getAttribute('aria-activedescendant')).toBe(matches.at(-1)?.id);
  await press(input, 'ArrowDown');
  expect(matches[0].getAttribute('aria-selected')).toBe('true');
  await press(input, 'Escape');
  expect(within(view.host).queryByRole('listbox')).toBeNull();
  await submit(input);
  expect(location.href).toBe(href);
  await press(input, 'ArrowDown');
  await submit(input);
  expect(location.hash).toBe('#smtpHost');
  expect(location.search).toBe('?returnTo=setup');
  expect(document.activeElement).toBe(host);
  expect(host.value).toBe('draft.example.org');
  expect(push).not.toHaveBeenCalled();
});

it('offers a separate tab for a different route only while a real form has unsaved edits', async () => {
  const input = await show();
  const host = view.host.querySelector<HTMLInputElement>('#smtpHost')!;
  await change(host, 'draft.example.org');
  await act(async () => input.focus());
  await change(input, 'GDPR');
  const choice = within(view.host).getByRole('option');
  expect(choice.getAttribute('target')).toBe('_blank');
  expect(choice.textContent).toContain('ungespeicherten Änderungen');
  expect(choice.getAttribute('href')).toBe('/admin/legal/datenschutz#legal-content');
  await act(async () => host.focus());
  expect(within(view.host).queryByRole('listbox')).toBeNull();
  await change(host, 'example.org');
  await act(async () => input.focus());
  const regular = within(view.host).getByRole('option');
  expect(regular.getAttribute('target')).toBeNull();
  await click(regular);
  expect(push).toHaveBeenCalledWith('/admin/legal/datenschutz#legal-content', { scroll: false });
});

it('keeps forms intact on no matches or outside dismissal and reveals disabled fields', async () => {
  const input = await show();
  await change(input, 'missing settings name');
  expect(within(view.host).getByRole('option').getAttribute('aria-disabled')).toBe('true');
  await submit(input);
  expect(push).not.toHaveBeenCalled();
  await click(within(view.host).getByRole('button', { name: 'Einstellungssuche löschen' }));
  expect(input.value).toBe('');
  await change(input, 'missing settings name');
  await act(async () => { fireEvent.pointerDown(document.body); });
  expect(input.getAttribute('aria-expanded')).toBe('false');
  await change(input, 'smtp port');
  await click(within(view.host).getByRole('option'));
  expect(document.activeElement).toBe(view.host.querySelector('#smtpPort')?.parentElement);
});

it('detects changes to selects, checkboxes and textareas while ignoring hidden metadata', async () => {
  view = await mount(<main id="main-content"><form method="post">
    <input type="hidden" name="revision" defaultValue="r" /><textarea name="draft" defaultValue="draft" />
    <input name="active" type="checkbox" /><select name="locale"><option>DE</option><option>EN</option></select>
    <select name="labels" multiple defaultValue={['a']}><option>a</option><option>b</option></select>
  </form></main>);
  view.host.querySelector('input')!.value = 's';
  expect(hasUnsavedAdminFields()).toBe(false);
  const select = view.host.querySelector('select')!;
  select.selectedIndex = 1;
  expect(hasUnsavedAdminFields()).toBe(true);
  select.selectedIndex = 0;
  const checkbox = view.host.querySelector<HTMLInputElement>('[name=active]')!;
  checkbox.checked = true;
  expect(hasUnsavedAdminFields()).toBe(true);
  checkbox.checked = false;
  view.host.querySelector('textarea')!.value = 'changed';
  expect(hasUnsavedAdminFields()).toBe(true);
});

it('reveals collapsed destinations or focuses a service error if the field is unavailable', async () => {
  view = await mount(<main id="main-content"><details><summary>Mail</summary><input id="smtpHost" /></details>
    <p role="alert">API unavailable</p></main>);
  history.replaceState(null, '', '#smtpHost');
  focusAdminSetting();
  expect(view.host.querySelector('details')!.open).toBe(true);
  expect(document.activeElement?.id).toBe('smtpHost');
  history.replaceState(null, '', '#swaggerEnabled');
  focusAdminSetting();
  expect(document.activeElement).toBe(within(view.host).getByRole('alert'));
});
