import { redirect } from 'next/navigation';
import { currentUser, requireSessionBearer } from '../../lib/session';
import { canManageDocuments, canReadDocuments } from '../../lib/nav';
import { getDocument, listDocumentFolders, listDocumentTags, listLibraryDocuments, type LibraryDocumentQuery } from '../../lib/document-api';
import { loginHref, safeReturnTo } from '../../lib/return-to';
import { DocumentLibrary } from './DocumentLibrary';

type Search = { q?: string; folderId?: string; tagId?: string; status?: string; offset?: string; sort?: string; documentId?: string; new?: string; returnTo?: string };

function valueOrDefault<T>(result: PromiseSettledResult<T>, fallback: T): T {
  return result.status === 'fulfilled' ? result.value : fallback;
}

export default async function DocumentsPage({ searchParams }: { searchParams: Promise<Search> }) {
  const params = await searchParams;
  const user = await currentUser();
  if (!user) redirect(loginHref('/documents', params));
  if (!canReadDocuments(user.roles)) redirect('/');
  const authorization = await requireSessionBearer();
  const status = ['active', 'archived', 'all'].includes(params.status ?? '') ? params.status as LibraryDocumentQuery['status'] : 'active';
  const sort = ['title', 'key', 'year', 'created'].includes(params.sort ?? '') ? params.sort as LibraryDocumentQuery['sort'] : 'created';
  const offsetValue = Number(params.offset ?? 0);
  const query: LibraryDocumentQuery = {
    q: params.q?.slice(0, 500), folderId: params.folderId, tagId: params.tagId, status, sort,
    offset: Number.isInteger(offsetValue) && offsetValue >= 0 ? offsetValue : 0, limit: 30,
  };
  const results = await Promise.allSettled([
    listLibraryDocuments(query, authorization), listDocumentFolders(authorization), listDocumentTags(authorization),
    params.documentId ? getDocument(params.documentId, undefined, authorization) : Promise.resolve(null),
  ]);
  const [library, folderList, tagList, selected] = results;
  const page = valueOrDefault(library, { items: [], total: 0, offset: query.offset ?? 0, limit: 30 });
  const folders = valueOrDefault(folderList, []);
  const tags = valueOrDefault(tagList, []);
  const document = valueOrDefault(selected, null);
  const failed = results.some(result => result.status === 'rejected');
  const returnTo = params.returnTo ? safeReturnTo(params.returnTo, '/documents') : undefined;
  return <DocumentLibrary initialPage={page} initialFolders={folders} initialTags={tags} initialQuery={query}
    initialDocument={document} initialNew={params.new === '1'} writable={canManageDocuments(user.roles)} initialError={failed} returnTo={returnTo} />;
}
