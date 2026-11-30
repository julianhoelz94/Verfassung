'use client';

import { NavigatingActionForm } from './NavigatingActionForm';

import { T, useTranslation } from './TranslationProvider';
import { ui } from '../../lib/messages';
import { reviewUi } from '../../lib/ui-review-messages';
import { usability } from '../../lib/usability-messages';
import { usePathname, useSearchParams } from 'next/navigation';
import { logoutAction } from '../login/actions';
import {
  avatarInitial,
  canVisitAdmin,
  isCurrentNavHref,
  isImportPage,
  menuSections,
  primaryNavLinks,
  versionIdFromPath,
  type MenuSection,
  type NavUser,
} from '../../lib/nav';
import { Badge } from './ui';
import { MenuDisclosure } from './MenuDisclosure';
import { SiteSearchForm } from './SiteSearchForm';
import { AdminSettingsSearch } from '../admin/AdminSettingsSearch';
import { isAdminWorkspacePath } from '../../lib/admin-sections';
import { ReaderIcon } from './ReaderIcon';

type SiteHeaderProps = {
  user: NavUser | null;
  identityUnavailable?: boolean;
  needsReviewCount?: number;
  anonymousBrowsingAllowed?: boolean;
  setupInProgress?: boolean;
};

function MenuSectionList({
  sections,
  pathname,
  user,
}: {
  sections: MenuSection[];
  pathname: string;
  user: NavUser | null;
}) {
  const t = useTranslation();
  const query = useSearchParams().toString();
  return (
    <>
      {sections.map(section => renderMenuSection(section, pathname, user, t, query))}
    </>
  );
}

function setupMenuSections(user: NavUser | null): MenuSection[] {
  if (!user) return [];
  return [
    { id: 'identity', identity: user, links: [] },
    { id: 'account', links: [{ href: '/setup', label: 'Continue setup', message: reviewUi.resumeSetup }] },
  ];
}

function HeaderSearch({ user, pathname, setupInProgress, anonymousBrowsingAllowed, inline = false }: {
  user: NavUser | null; pathname: string; setupInProgress: boolean; anonymousBrowsingAllowed: boolean; inline?: boolean;
}) {
  if (setupInProgress || pathname === '/search' || versionIdFromPath(pathname) || (!user && !anonymousBrowsingAllowed)) return null;
  const position = inline ? 'inline' : 'phone';
  const search = user && canVisitAdmin(user.roles) && isAdminWorkspacePath(pathname)
    ? <AdminSettingsSearch id={`header-settings-${position}`} inline={inline} />
    : <SiteSearchForm id={`header-search-${position}`} className={inline ? 'search-inline' : undefined}
        submitVisible={!inline} ariaLabel={inline ? ui.searchForm.headerSearch : ui.searchForm.mobileSearch} />;
  return inline ? search : <div className="search-row">{search}</div>;
}

export function SiteHeader({ user, identityUnavailable = false, needsReviewCount = 0, anonymousBrowsingAllowed = true, setupInProgress = false }: SiteHeaderProps) {
  const t = useTranslation();
  const pathname = usePathname();
  const query = useSearchParams().toString();
  const links = setupInProgress ? [] : primaryNavLinks(user, false, anonymousBrowsingAllowed);
  const sections = setupInProgress
    ? setupMenuSections(user)
    : menuSections(user, false, needsReviewCount, anonymousBrowsingAllowed);
  const searchProps = { user, pathname, setupInProgress, anonymousBrowsingAllowed };
  return (
    <header className="topbar">
      <div className="topbar-inner">
        <a className="brand" href={setupInProgress && user ? '/setup' : '/'}>
          <span className="brand-mark" aria-hidden="true">
            <ReaderIcon name="book" />
          </span>
          <span className="brand-name"><T value={ui.components.siteheader.constitutionAtlas} /></span>
        </a>
        <nav className="nav-primary" aria-label={t(ui.accessibility.primaryNavigation)}>
          {links.map((link) => (
            <a
              key={link.href}
              href={link.href}
              aria-current={isCurrentNavHref(pathname, link.href, query) ? 'page' : undefined}
            >
              {link.message ? t(link.message) : link.label}
            </a>
          ))}
        </nav>
        <div className="topbar-actions">
          <HeaderSearch {...searchProps} inline />
          {user ? (
            <MenuDisclosure
              key={pathname}
              label={ui.searchForm.accountMenu}
              trigger={
                <>
                  <span className="menu-trigger-phone" aria-hidden="true">
                    ☰
                  </span>
                  <span className="avatar menu-trigger-desktop">{avatarInitial(user.email)}</span>
                </>
              }
            >
              <MenuSectionList sections={sections} pathname={pathname} user={user} />
            </MenuDisclosure>
          ) : (
            <>
              <a className={setupInProgress ? 'btn btn-sm' : 'btn btn-sm login-desktop'} href="/login">
                <T value={ui.components.siteheader.logIn} />{" "}</a>
              {!setupInProgress ? <MenuDisclosure key={pathname} className="menu-phone" label={ui.searchForm.menu} trigger={<span aria-hidden="true">☰</span>}>
                <MenuSectionList sections={sections} pathname={pathname} user={user} />
              </MenuDisclosure> : null}
            </>
          )}
        </div>
      </div>
      <HeaderSearch {...searchProps} />
      {identityUnavailable ? (
        <p className="muted header-status" role="status">
          <T value={ui.components.siteheader.signInIsTemporarilyUnavailable} />{" "}</p>
      ) : null}
    </header>
  );
}

/** Keeps the existing disclosure groups active for their route family. */
function sectionActive(id: string, pathname: string, query: string): boolean {
  if (isImportPage(pathname, query)) return id === 'primary';
  if (id === 'editorial') return pathname.startsWith('/editor');
  if (id === 'admin') return pathname.startsWith('/admin');
  return !pathname.startsWith('/editor') && !pathname.startsWith('/admin') && !pathname.startsWith('/account');
}

/** Renders one menu entry in place, retaining keyed disclosure and account form identity. */
function renderMenuSection(section: MenuSection, pathname: string, user: NavUser | null, t: ReturnType<typeof useTranslation>, query: string) {

        const links = <>{section.links.map(link => (
          <a key={link.href} href={link.href} aria-current={isCurrentNavHref(pathname, link.href, query) ? 'page' : undefined}>
            {link.message ? t(link.message) : link.label}{link.badgeCount ? <Badge tone="changed">{link.badgeCount}</Badge> : null}
          </a>
        ))}</>;
        const className = section.phoneOnly ? 'menu-group nav-dup' : 'menu-group';
        if (section.id === 'editorial' || section.id === 'admin' || section.id === 'primary') {
          const active = sectionActive(section.id, pathname, query);
          const count = section.links.reduce((sum, link) => sum + (link.badgeCount ?? 0), 0);
          return <details key={section.id} className={`${className} menu-section`} open={active}>
            <summary>{section.id === 'primary' ? t(usability.browse) : section.headingMessage ? t(section.headingMessage) : section.heading}{count ? <Badge tone="changed">{count}</Badge> : null}</summary>
            {links}
          </details>;
        }
        return <div key={section.id} className={className}>
          {section.identity ? <div className="menu-user"><div>{section.identity.email}</div></div> : null}
          {section.heading ? <div className="menu-label">{section.headingMessage ? t(section.headingMessage) : section.heading}</div> : null}
          {links}
          {section.id === 'account' && user ? <NavigatingActionForm action={logoutAction}>
            <button type="submit"><T value={ui.components.siteheader.signOut} /></button>
          </NavigatingActionForm> : null}
        </div>;
}
