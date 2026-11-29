import { NavigatingActionForm } from '../../../components/NavigatingActionForm';
import { T } from '../../../components/TranslationProvider';
import { ui } from '../../../../lib/messages';
import { AdminForbidden } from '../../../components/AdminForbidden';
import { WorkspacePage } from '../../../components/layout/templates';
import { Alert, Button, Card, PageHeader } from '../../../components/ui';
import { requireAdminPage } from '../../../../lib/admin';
import { requireSessionBearer } from '../../../../lib/session';
import { adminImprintDetails, adminLegalPage, adminLegalPageRevisions, type LegalPageKey } from '../../../../lib/legal-pages';
import { exampleLegalPage } from '../../../../lib/legal-page-examples';
import { publishLegalPageAction, saveLegalDraftAction } from './actions';
import { notFound } from 'next/navigation';
import { currentLocale } from '../../../../lib/server-locale';
import Link from 'next/link';
import { message } from '../../../../lib/messages';
import { reviewUi } from '../../../../lib/ui-review-messages';
import { LocalizedRegion } from '../../../components/LocalizedRegion';
import { Inline, Stack } from '../../../components/layout/Layout';

export default async function AdminLegalPage({
  params,
  searchParams,
}: {
  params: Promise<{ key: string }>;
  searchParams: Promise<{ error?: string; saved?: string; published?: string }>;
}) {
  const { key } = await params;
  if (!['impressum', 'datenschutz', 'impressum_en', 'datenschutz_en'].includes(key)) notFound();
  if (!(await requireAdminPage(`/admin/legal/${key}`, await searchParams))) return <AdminForbidden title={ui.forbidden.legalPages} />;
  const bearer = await requireSessionBearer();
  const state = await adminLegalPage(key as LegalPageKey, bearer);
  const revisions = await adminLegalPageRevisions(key as LegalPageKey, bearer);
  const imprintDetails = key.startsWith('impressum') ? await adminImprintDetails(bearer) : null;
  const imprintDraftIncomplete = key.startsWith('impressum') && !imprintDetails?.draft;
  const paramsMessage = await searchParams;
  const errorMessage = legalErrorMessage(paramsMessage.error);
  const locale = await currentLocale();
  const title = message(locale, key.startsWith('impressum') ? ui.legal.imprint : ui.legal.privacyNotice);
  return (
    <WorkspacePage width="reading" header={<PageHeader title={<T value={key.startsWith('impressum') ? ui.legal.editImprint : ui.legal.editPrivacyNotice} />} meta={<T value={ui.attrs.adminLegalKeyPagePageHeaderMeta} />} />}>
      <p><Link href="/setup"><T value={{ en: 'Return to setup', de: 'Zurück zur Einrichtung' }} /></Link></p>

      {renderLegalNavigation(key, title)}
      {paramsMessage.error ? <Alert tone="error"><T value={errorMessage} /></Alert> : null}
      {paramsMessage.saved ? <Alert tone="info"><T value={ui.admin.legal.key.page.draftSavedThePublicPageHasNot} /></Alert> : null}
      {paramsMessage.published ? <Alert tone="info"><T value={ui.admin.legal.key.page.publishedRevisionUpdated} /></Alert> : null}
      {key.startsWith('impressum') && state?.published && !state.published.separateContact ? <Alert tone="info"><T value={ui.remainingStatus.legacyImprint} /></Alert> : null}
      <Card>
        <NavigatingActionForm action={saveLegalDraftAction}>
          <input type="hidden" name="key" value={key} />
          <input type="hidden" name="expectedRevision" value={state?.draft?.revision ?? 0} />
          {imprintDetails ? <Stack as="fieldset" className="imprint-contact-fields">
            <legend><T value={ui.legal.imprintDetails} /></legend>
            <p><T value={ui.legal.sharedContactHelp} /></p>
            <input type="hidden" name="expectedContactRevision" value={imprintDetails.draft?.revision ?? 0} />
            {(['name', 'streetAddress', 'postalCode', 'city', 'country', 'email'] as const).map((field) => <label className="imprint-contact-field" key={field}>
              <T value={ui.legal[field]} />
              <input name={field} type={field === 'email' ? 'email' : 'text'} readOnly={imprintDetails.managedFields?.includes(field)} required maxLength={255} defaultValue={imprintDetails.draft?.[field] ?? ''} />
            </label>)}
          </Stack> : null}
          <label htmlFor="legal-content">{title} <T value={ui.admin.legal.key.page.text} /></label>
          <textarea id="legal-content" name="content" rows={18} maxLength={30000} required defaultValue={state?.draft?.content ?? exampleLegalPage(key as LegalPageKey)} />
          <p className="muted"><T value={ui.admin.legal.key.page.theInitialExampleUsesFictionalDetailsReplace} /></p>
          {key.startsWith('impressum') ? <p className="muted"><T value={ui.remainingStatus.imprintBodyHelp} /></p> : null}
          <Button variant="primary"><T value={ui.admin.legal.key.page.saveDraft} /></Button>
        </NavigatingActionForm>
      </Card>
      {renderLegalPublication({ key, state, imprintDetails, imprintDraftIncomplete, locale })}
      {revisions.length > 0 ? (
        <Card>
          <h2><T value={ui.admin.legal.key.page.revisionHistory} /></h2>
          <ul>
            {revisions.map((revision) => (
              <li key={revision.revision}>
                <details>
                  <summary><T value={ui.admin.legal.key.page.revision} />{" "}{revision.revision} · {new Date(revision.createdAt).toLocaleString(locale === 'de' ? 'de-DE' : 'en-US')}{state?.published?.revision === revision.revision ? ` · ${message(locale, ui.legal.published)}` : ''}</summary>
                  <pre className="legal-page-content">{revision.content}</pre>
                  <NavigatingActionForm action={saveLegalDraftAction}>
                    <input type="hidden" name="key" value={key} />
                    <input type="hidden" name="expectedRevision" value={state?.draft?.revision ?? 0} />
                    <input type="hidden" name="content" value={revision.content} />
                    <Button><T value={ui.admin.legal.key.page.restoreAsNewDraft} /></Button>
                  </NavigatingActionForm>
                </details>
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
    </WorkspacePage>
  );
}

function renderLegalNavigation(key: string, title: string) {
  const englishSuffix = key.endsWith('_en') ? '_en' : '';
  const topic = key.startsWith('impressum') ? 'impressum' : 'datenschutz';
  return (
    <>
      <LocalizedRegion as="nav" className="section-nav" label={reviewUi.legalPages}>
        <a href={`/admin/legal/impressum${englishSuffix}`} aria-current={key.startsWith('impressum') ? 'page' : undefined}><T value={ui.legal.imprint} /></a>
        <a href={`/admin/legal/datenschutz${englishSuffix}`} aria-current={key.startsWith('datenschutz') ? 'page' : undefined}><T value={ui.legal.privacyNotice} /></a>
      </LocalizedRegion>
      <Inline as="nav" className="inline-actions" aria-label={title}>
        <a href={`/admin/legal/${topic}`}><T value={ui.legal.germanVersion} /></a>
        <a href={`/admin/legal/${topic}_en`}><T value={ui.legal.englishVersion} /></a>
      </Inline>
    </>
  );
}

/** Retains pinned draft/contact revisions and the original saved-preview publication guard. */
function renderLegalPublication({ key, state, imprintDetails, imprintDraftIncomplete, locale }: {
  key: string; state: Awaited<ReturnType<typeof adminLegalPage>>;
  imprintDetails: Awaited<ReturnType<typeof adminImprintDetails>>;
  imprintDraftIncomplete: boolean; locale: Awaited<ReturnType<typeof currentLocale>>;
}) {
  return (
      <Card>
        <h2><T value={ui.admin.legal.key.page.publication} /></h2>
        <p><T value={ui.legal.reviewSavedDraft} /></p>
        <p><T value={ui.admin.legal.key.page.publishedRevision} />{" "}{state?.published?.revision ?? message(locale, ui.legal.none)}<T value={ui.admin.legal.key.page.draftRevision} />{" "}{state?.draft?.revision ?? message(locale, ui.legal.none)}.</p>
        {state?.draft ? (
          <NavigatingActionForm action={publishLegalPageAction}>
            <input type="hidden" name="key" value={key} />
            <input type="hidden" name="expectedRevision" value={state.draft.revision} />
            {key.startsWith('impressum') ? <input type="hidden" name="expectedContactRevision" value={imprintDetails?.draft?.revision ?? 0} /> : null}
            <details open>
              <summary><T value={ui.legal.savedPreview} /></summary>
              <pre className="legal-page-content">{state.draft.content}</pre>
              {imprintDetails?.draft ? <address>
                {imprintDetails.draft.name}<br />{imprintDetails.draft.streetAddress}<br />
                {imprintDetails.draft.postalCode} {imprintDetails.draft.city}<br />
                {imprintDetails.draft.country}<br />{imprintDetails.draft.email}
              </address> : null}
            </details>
            {imprintDraftIncomplete ? <p><T value={ui.legal.errors.contact_required} /></p> : null}
            <Button variant="primary" disabled={imprintDraftIncomplete}><T value={key.startsWith('impressum') ? ui.legal.publishImprint : ui.admin.legal.key.page.publishReviewedText} /></Button>
          </NavigatingActionForm>
        ) : null}
      </Card>
  );
}

/** Maps only own known legal error keys, retaining the generic save failure for unknown values. */
function legalErrorMessage(error: string | undefined) {
  return Object.prototype.hasOwnProperty.call(ui.legal.errors, error ?? '')
    ? ui.legal.errors[error as keyof typeof ui.legal.errors]
    : ui.admin.legal.key.page.theLegalPageCouldNotBeSaved;
}
