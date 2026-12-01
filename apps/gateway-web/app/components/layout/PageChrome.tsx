import type { ComponentPropsWithRef, ComponentPropsWithoutRef, HTMLAttributes, ReactNode, Ref } from 'react';
import { PageMain } from '../PageMain';
import styles from './PageChrome.module.css';

export type PageContentsItem = { id: string; href: string; label: ReactNode; description?: ReactNode; children?: PageContentsItem[] };

/** Edge-to-edge chrome. Each content section supplies its own gutter. */
export function FullWidthPage({ template, className, ...props }: ComponentPropsWithoutRef<'main'> & { template: 'collection' | 'reader' | 'workspace' | 'settings' }) {
  return <PageMain {...props} data-template={template} className={[styles.page, className].filter(Boolean).join(' ')} />;
}

export function PageChromeSurface({ className, ...props }: ComponentPropsWithRef<'div'>) {
  return <div {...props} className={[styles.surface, className].filter(Boolean).join(' ')} />;
}

export function PageBreadcrumbs({ className, ...props }: ComponentPropsWithoutRef<'div'>) {
  return <div {...props} className={[styles.breadcrumbs, className].filter(Boolean).join(' ')} />;
}

export function PageMenuFrame({ className, ...props }: ComponentPropsWithRef<'div'>) {
  return <div {...props} className={[styles.menuFrame, className].filter(Boolean).join(' ')} />;
}

export function PageMenuBar({ as: Element = 'div', label, compact = false, className, ...props }: HTMLAttributes<HTMLElement> & { as?: 'div' | 'nav'; label: string; compact?: boolean }) {
  return <Element {...props} aria-label={label} className={[styles.menuBar, compact ? styles.compact : undefined, className].filter(Boolean).join(' ')} />;
}

export function PageMenuDivider() {
  return <span className={styles.divider} aria-hidden="true" />;
}

export function PageContentsLayout({ navigation, navigationId, navigationRef, expanded, children }: {
  navigation: ReactNode; navigationId: string; navigationRef?: Ref<HTMLElement>; expanded: boolean; children: ReactNode;
}) {
  const showNavigation = Boolean(navigation) && expanded;
  return <div className={styles.layout} data-navigation={showNavigation}>
    <aside ref={navigationRef} className={styles.navigation} hidden={!showNavigation} id={navigationId}>{navigation}</aside>
    {children}
  </div>;
}

export function PageContentsBody({ className, ...props }: ComponentPropsWithoutRef<'section'>) {
  return <section {...props} className={[styles.body, className].filter(Boolean).join(' ')} />;
}

export function PageContentsNavigation({ items, label, title, currentId, onSelect, children }: {
  items: PageContentsItem[]; label: string; title: ReactNode; currentId?: string; onSelect?: (id: string) => void; children?: ReactNode;
}) {
  function list(entries: PageContentsItem[], nested = false): ReactNode {
    return <ol className={nested ? styles.nested : undefined}>{entries.map(item => <li key={item.id}>
      <a href={item.href} aria-current={currentId === item.id ? 'true' : undefined} onClick={() => onSelect?.(item.id)}>{item.label}{item.description ? <span>{item.description}</span> : null}</a>
      {item.children?.length ? list(item.children, true) : null}
    </li>)}</ol>;
  }
  return <nav className={styles.contents} aria-label={label}><h2 className={styles.eyebrow}>{title}</h2>{list(items)}{children}</nav>;
}
