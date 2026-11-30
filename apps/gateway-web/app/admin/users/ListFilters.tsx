'use client';

import { useState } from 'react';
import { ui } from '../../../lib/messages';
import { T, useTranslation } from '../../components/TranslationProvider';
import { WorkCollectionFilters } from '../../components/layout/WorkCollection';
import collection from '../../components/layout/WorkCollection.module.css';
import type { useListLocation } from './ManagementControls';

type Filter = { field: string; label: string; options: { value: string; label: string }[] };

export function ListFilters({ location, searchId, searchLabel, filters }: {
  location: ReturnType<typeof useListLocation>; searchId?: string; searchLabel: string; filters: Filter[];
}) {
  const t = useTranslation();
  const [expanded, setExpanded] = useState(false);
  const active = filters.filter(({ field }) => location.params.get(field));
  const query = location.params.get('q') ?? '';
  return <WorkCollectionFilters searchId={searchId} searchLabel={searchLabel} placeholder={searchLabel} query={query}
    onQuery={q => location.change({ q })} clearLabel={t({ en: 'Clear search', de: 'Suche löschen' })}
    filterLabel={t({ en: 'Filters', de: 'Filter' })} expanded={expanded} onExpanded={setExpanded}
    activeCount={active.length} chipsLabel={t({ en: 'Active filters', de: 'Aktive Filter' })}
    chips={active.length > 0 && active.map(({ field, label, options }) => {
      const value = location.params.get(field);
      const selected = options.find(option => option.value === value)?.label ?? value;
      return <button type="button" key={field} className={collection.chip} onClick={() => location.change({ [field]: '' })}
        aria-label={t({ en: 'Remove filter', de: 'Filter entfernen' }) + ': ' + label + ' – ' + selected}>{selected} <span aria-hidden="true">×</span></button>;
    })}>
    <div className={collection.filterFields}>{filters.map(({ field, label, options }) =>
      <label key={field}>{label}<select value={location.params.get(field) ?? ''} onChange={event => location.change({ [field]: event.target.value })}>
        <option value=""><T value={ui.admin.users.page.all} /></option>
        {options.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select></label>
    )}</div>
  </WorkCollectionFilters>;
}
