import { currentLocale } from '../../../lib/server-locale';
import { T } from '../../components/TranslationProvider';
import { ui } from '../../../lib/messages';
import { listDocumentLinkEvents, listDocumentLinks, listLibraryDocuments, listDocumentFolders } from '../../../lib/document-api';
import { currentUser, requireSessionBearer } from '../../../lib/session';
import { canManageDocuments, canReadDocuments } from '../../../lib/nav';
import { canChangeDocumentLinks, isMaterialTarget, type EditableDocumentTarget } from '../../../lib/document-target';
import { DocumentManager } from './DocumentManager';
import { Alert } from '../../components/ui';
import { Stack } from '../../components/layout/Layout';
import surfaceStyles from '../../components/surfaces.module.css';

type DocumentLinksProps = {
  heading?: string;
  hideWhenEmpty?: boolean;
  headingLevel?: 'h2' | 'h3' | 'h4';
  targetType: EditableDocumentTarget;
  targetId: string;
  scopeRevisionId?: string | null;
  returnTo: string;
  canEdit: boolean;
};

export async function DocumentLinks(props: DocumentLinksProps) {
  const locale = await currentLocale();
  const { canEdit, canCreate, authorization } = await documentLinkPermissions(props);
  const [linksResult, documentsResult, eventsResult, foldersResult] = await Promise.allSettled([
    listDocumentLinks(props.targetType, props.targetId, props.scopeRevisionId, authorization),
    canEdit ? listLibraryDocuments({ status: 'active', offset: 0, limit: 30, sort: 'title' }, authorization!) : Promise.resolve({ items: [], total: 0, offset: 0, limit: 30 }),
    authorization ? listDocumentLinkEvents(props.targetType, props.targetId, authorization, props.scopeRevisionId) : Promise.resolve([]),
    canEdit ? listDocumentFolders(authorization!) : Promise.resolve([]),
  ]);
  const unavailable = linksResult.status === 'rejected' || documentsResult.status === 'rejected' || eventsResult.status === 'rejected';
  const links = linksResult.status === 'fulfilled' ? linksResult.value : [];
  const page = documentsResult.status === 'fulfilled' ? documentsResult.value : { items: [], total: 0 };
  const documents = page.items;
  const events = eventsResult.status === 'fulfilled' ? eventsResult.value : [];
  if (props.hideWhenEmpty && !canEdit && !unavailable && !links.length && !events.length) return null;
  const available = documents.filter(document => document.status === 'active');
  const supplementary = ['import_job', 'setup_proposal', 'migration_run'].includes(props.targetType);
  const heading = props.heading ?? (supplementary ? (locale === 'de' ? 'Ergänzende Belege' : 'Supplementary evidence') : undefined);
  return <Stack as="section" className={surfaceStyles.card}>
    {unavailable ? <Alert tone="error"><T value={ui.editor.documents.documentlinks.documentServiceIsUnavailableLinksMayBe} /></Alert> : null}
    {supplementary ? <p><T value={{ en: 'Additional references for this review. Captured source files and checksums stay unchanged.', de: 'Zusätzliche Belege für diese Prüfung. Erfasste Quelldateien und Prüfsummen bleiben unverändert.' }} /></p> : null}
    <DocumentManager heading={heading} headingLevel={props.headingLevel} canCreate={canCreate} key={`${props.targetType}:${props.targetId}:${props.scopeRevisionId ?? ''}`} links={links} documents={available}
      revisions={{}} documentTotal={page.total} folders={foldersResult.status === 'fulfilled' ? foldersResult.value : []} remoteSearch
      targetType={props.targetType} targetId={props.targetId} scopeRevisionId={props.scopeRevisionId} canEdit={canEdit && !unavailable} />
    {events.length ? <details><summary><T value={ui.editor.documents.documentlinks.linkHistory} /></summary><ol>{events.map((event) => <li key={event.id}>
      <T value={event.action === 'attach' ? ui.editor.documents.documentlinks.attached : ui.editor.documents.documentlinks.detached} /> · <a href={`/documents?documentId=${encodeURIComponent(event.documentId)}`}>{event.documentId}</a> · {new Date(event.occurredAt).toLocaleString(locale)}
    </li>)}</ol></details> : null}
  </Stack>;
}

async function documentLinkPermissions(props: DocumentLinksProps) {
  const user = await currentUser();
  const canEdit = props.canEdit && !!user && canChangeDocumentLinks(user.roles, props.targetType);
  const canCreate = canEdit && !!user && canManageDocuments(user.roles);
  const authorization = isMaterialTarget(props.targetType) && (!user || !canReadDocuments(user.roles)) ? undefined : await requireSessionBearer();
  return { canEdit, canCreate, authorization };
}
