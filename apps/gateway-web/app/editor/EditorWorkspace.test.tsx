import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { fireEvent, getByRole } from '@testing-library/dom';
import { expect, it } from 'vitest';
import { EditorNavigationProvider, EditorNavigationToggle, EditorWorkspace } from './EditorWorkspace';

it('reclaims navigation width without remounting unsaved document fields', async () => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  localStorage.clear();
  const host = document.createElement('div'); document.body.appendChild(host); const root = createRoot(host);
  await act(async () => root.render(<EditorNavigationProvider><div role="toolbar"><EditorNavigationToggle /></div><EditorWorkspace navigation={<nav>Article 1</nav>}><input aria-label="Draft" defaultValue="Original" /></EditorWorkspace></EditorNavigationProvider>));
  const field = host.querySelector('input')!; field.value = 'Unsaved wording';
  expect(host.querySelector('[hidden]')?.textContent).toContain('Article 1');
  expect(host.querySelector('[role="toolbar"] button')?.getAttribute('aria-controls')).toBe(host.querySelector('[hidden]')?.id);
  await act(async () => fireEvent.click(getByRole(host, 'button', { name: 'Show article navigation' })));
  expect(host.querySelector('[data-navigation="shown"]')).not.toBeNull();
  expect(localStorage.getItem('atlas-editor-navigation')).toBe('shown');
  await act(async () => fireEvent.click(getByRole(host, 'button', { name: 'Hide article navigation' })));
  expect(host.querySelector('input')).toBe(field);
  expect(field.value).toBe('Unsaved wording');
  await act(async () => root.unmount()); host.remove();
  localStorage.clear();
});

it('restores the explicit navigation view preference on a new page', async () => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  localStorage.setItem('atlas-editor-navigation', 'shown');
  const host = document.createElement('div'); document.body.append(host); const root = createRoot(host);
  await act(async () => root.render(<EditorNavigationProvider><EditorWorkspace navigation={<nav>Article 20</nav>}>Document</EditorWorkspace></EditorNavigationProvider>));
  expect(host.querySelector('[data-navigation="shown"]')).not.toBeNull();
  await act(async () => root.unmount()); host.remove(); localStorage.clear();
});
