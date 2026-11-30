import { expect, it, vi } from 'vitest';
import { change, click, mount } from '../../../test/dom';
import { hasUnsavedAdminFields } from '../admin-unsaved-fields';
import { AnonymousBrowsingForm } from './AnonymousBrowsingForm';

vi.mock('./actions', () => ({ saveAnonymousBrowsingAction: vi.fn() }));

it('retains edited request limits when anonymous access is switched off and on', async () => {
  const policy = {
    allowed: true,
    perIp: { requests: 10, windowValue: 1, windowUnit: 'minutes' as const },
    total: { requests: 100, windowValue: 1, windowUnit: 'hours' as const },
  };
  const view = await mount(<main id="main-content"><AnonymousBrowsingForm policy={policy} /></main>);
  try {
    const form = view.host.querySelector('form')!;
    const allowed = form.elements.namedItem('allowed') as HTMLInputElement;
    const perIp = form.elements.namedItem('perIpRequests') as HTMLInputElement;
    expect(hasUnsavedAdminFields()).toBe(false);
    await change(perIp, '25');
    expect(hasUnsavedAdminFields()).toBe(true);
    await click(allowed);
    expect(view.host.querySelector('[role="status"]')?.textContent).toContain('0 requests per IP');
    expect(new FormData(form).has('perIpRequests')).toBe(false);
    expect(perIp.value).toBe('25');
    await click(allowed);
    expect(new FormData(form).get('perIpRequests')).toBe('25');
    expect(new FormData(form).get('totalRequests')).toBe('100');
  } finally {
    await view.close();
  }
});
