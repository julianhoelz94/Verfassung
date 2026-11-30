import Link from 'next/link';
import { ArrowRight } from 'lucide-react';
import { T } from '../components/TranslationProvider';
import { ui } from '../../lib/messages';
import { reviewUi } from '../../lib/ui-review-messages';
import { AdminForbidden } from '../components/AdminForbidden';
import { requireAdminPage } from '../../lib/admin';
import { adminSectionDetails, type AdminSection } from '../../lib/admin-sections';
import { Inline } from '../components/layout/Layout';
import { WorkCollectionGroup, WorkCollectionRow, WorkCollectionSection } from '../components/layout/WorkCollection';
import collection from '../components/layout/WorkCollection.module.css';
import { AdminSectionIcon, AdminWorkspace } from './AdminWorkspace';

const groups = [
  { title: reviewUi.peopleAccess, sections: ['users', 'tokens', 'access'] },
  { title: { en: 'Website and content', de: 'Website und Inhalte' }, sections: ['settings', 'legal'] },
] as const;

function sectionRow(section: AdminSection) {
  const { href, label, title, description } = adminSectionDetails[section];
  return (
    <WorkCollectionRow key={section} icon={<AdminSectionIcon section={section} />}
      title={<Link href={href} className={collection.rowTitle}><T value={title ?? label} /></Link>}
      details={<T value={description} />} status={null}
      actions={<Link href={href} className={collection.rowAction}>
        <T value={{ en: 'Open', de: 'Öffnen' }} /><span className="sr-only"> · <T value={title ?? label} /></span>
        <ArrowRight size={15} aria-hidden="true" />
      </Link>} />
  );
}

export default async function AdminIndexPage() {
  if (!(await requireAdminPage())) return <AdminForbidden title={ui.forbidden.admin} />;
  return (
    <AdminWorkspace section="overview">
      <div className={collection.groups}>
        {groups.map(group => (
          <WorkCollectionGroup key={group.title.en} title={<T value={group.title} />}>
            <WorkCollectionSection>{group.sections.map(sectionRow)}</WorkCollectionSection>
          </WorkCollectionGroup>
        ))}
        <section>
          <h3 className="section-title"><T value={{ en: 'Editorial work', de: 'Redaktionelle Arbeit' }} /></h3>
          <Inline gap="field">
            <Link href="/import"><T value={ui.admin.page.import} /></Link>
            <Link href="/admin/constitutions"><T value={ui.admin.page.outlines} /></Link>
          </Inline>
        </section>
      </div>
    </AdminWorkspace>
  );
}
