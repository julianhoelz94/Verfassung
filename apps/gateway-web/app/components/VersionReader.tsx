'use client';

import { cloneElement, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from 'react';
import type { ArticleSummary, ContentOutline, OrderedNode } from '../../lib/api';
import { orderedTargets } from '../../lib/ordered-content';
import { articleHeading, clipNodes, clipOrderedEntries, depthStopCount, depthStopLabels } from '../../lib/outline';
import { footnoteBacklinks, footnoteEntries, footnoteItems, type FootnoteItem } from '../../lib/footnotes';
import { readerPresentation, readReaderPreferences, type ReaderPreferences, type ReaderPublication } from '../../lib/reader';
import { readerPreferenceSnapshot, serverReaderPreferenceSnapshot, subscribeReaderPreferences, saveReaderPreferences } from '../../lib/reader-preferences';
import { clearReaderHighlights, findReaderText, highlightReaderMatches, type ReaderMatch } from '../../lib/reader-search';
import { readerUi as copy } from '../../lib/reader-messages';
import { ui } from '../../lib/messages';
import { changeTypeMessage, changeTypeTone } from '../../lib/ui-labels';
import { T, useTranslation } from './TranslationProvider';
import { ConstitutionText, ConstitutionArticleHeading, ConstitutionFootnotes, type OrderedNodeElement } from './ConstitutionText';
import { FootnoteProvider } from './Footnotes';
import { Badge } from './ui';
import { ReaderComparison } from './ReaderComparison';
import { ReaderIcon, type ReaderIconName } from './ReaderIcon';
import { ReaderArticle } from './ReaderArticle';
import styles from './VersionReader.module.css';
import { ReaderTranslationControl } from './ContentTranslationControlSlot';
import { WikiPanel } from './WikiPanel';
import { PageBreadcrumbs, PageChromeSurface, PageContentsBody, PageContentsLayout, PageContentsNavigation, PageMenuBar, PageMenuFrame, PageMenuDivider } from './layout/PageChrome';
import { useKeepContentsVisible, usePageChromeMetrics } from './layout/usePageChromeMetrics';
import { ReaderActions, ReaderDocument } from './ReaderActions';
import { ReadingPreferenceControls } from "./DocumentViewOptions";
import { readerActionIndex, type ReaderActionIndex } from '../../lib/reader-actions';
import { historyHref } from '../../lib/constitution-viewer';
import { SearchReturnLink } from './SearchReturnLink';

export type ReaderContext = {
  constitutionId: string; title: string; jurisdictionName: string; versionLabel: string;
  publications: ReaderPublication[]; overviewHref?: string; comparisonHref?: string; historyHref?: string;
  wikiState?: 'published' | 'empty' | 'unavailable'; editWikiHref?: string;
};
export type VersionReaderProps = {
  code?: string; jurisdictionId?: string; versionId: string; articles: ArticleSummary[];
  outline?: ContentOutline; canEditTitles?: boolean; language?: string;
  changeByArticle?: Record<string, string>; unchangedSinceLabel?: string; initialDepth?: 'summary' | 'full';
  context?: ReaderContext; breadcrumbs?: ReactNode; wiki?: ReactNode; details?: ReactNode;
  editorial?: ReactNode; notices?: ReactNode; footer?: ReactNode;
  initialPassage?: { id: string; legacyId?: string };
};

export function VersionReader(props: VersionReaderProps) {
  const entries = useMemo(() => props.articles.flatMap((article) => article.content ?? []), [props.articles]);
  const endnotes = useMemo(() => footnoteEntries(entries), [entries]);
  const backlinks = useMemo(() => footnoteBacklinks(entries), [entries]);
  const actionIndex = useMemo(() => readerActionIndex(props.articles, props.jurisdictionId ? `/jurisdictions/${props.jurisdictionId}/versions/${props.versionId}` : `/countries/${props.code}/versions/${props.versionId}`, props.context?.title ?? '', props.outline, endnotes), [props.articles, props.code, props.jurisdictionId, props.versionId, props.context?.title, props.outline, endnotes]);
  const notes = useMemo(() => footnoteItems(entries).map((note) => ({ ...note, references: (backlinks.get(note.logicalId) ?? []).map((id) => ({ id, label: actionIndex.references.get(id) ?? '' })) })), [entries, backlinks, actionIndex]);
  return <FootnoteProvider notes={notes}><ReaderSurface {...props} notes={notes} endnotes={endnotes} backlinks={backlinks} actionIndex={actionIndex} /></FootnoteProvider>;
}

/** Own the existing reader hooks, effects and commands without changing their execution order. */
function useReaderSurface({ code, jurisdictionId, versionId, articles, outline, canEditTitles = false, language,
  changeByArticle = {}, unchangedSinceLabel, initialDepth = 'full', context, breadcrumbs, wiki, details, editorial,
  notices, footer, notes, endnotes, backlinks, actionIndex, initialPassage }: VersionReaderProps & {
    actionIndex: ReaderActionIndex; notes: FootnoteItem[]; endnotes: ReturnType<typeof footnoteEntries>; backlinks: ReturnType<typeof footnoteBacklinks>;
  }) {
  const t = useTranslation();
  const viewer = useRef<HTMLDivElement>(null), sticky = useRef<HTMLDivElement>(null), documentRef = useRef<HTMLDivElement>(null);
  const searchInput = useRef<HTMLInputElement>(null), navigation = useRef<HTMLElement>(null);
  const savedPreferences = useSyncExternalStore(subscribeReaderPreferences, readerPreferenceSnapshot, serverReaderPreferenceSnapshot);
  const preferences = useMemo(() => { try { return readReaderPreferences(JSON.parse(savedPreferences)); } catch { return readReaderPreferences(null); } }, [savedPreferences]);
  const [panel, setPanel] = useState<'search' | 'compare' | 'wiki' | 'edit' | null>(null);
  const [menu, setMenu] = useState<'details' | 'preferences' | null>(null);
  const [query, setQuery] = useState(''), [matchCount, setMatchCount] = useState(0), [matchIndex, setMatchIndex] = useState(0);
  const matches = useRef<ReaderMatch[]>([]), anchor = useRef<{ element: HTMLElement; top: number } | null>(null);
  const shownOutline = useMemo(() => readerPresentation(outline, preferences.presentation), [outline, preferences.presentation]);
  const max = depthStopCount(outline), labels = depthStopLabels(outline).map((label, i) => i === 0 ? t(ui.readerDynamic.overview) : i === max - 1 ? t(ui.readerDynamic.fullText) : label);
  const [depth, setDepth] = useState(initialDepth === 'summary' ? 1 : max);
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set());
  const [current, setCurrent] = useState(articles[0]?.id ?? '');
  const readingArea = usePageChromeMetrics(viewer, sticky, navigation);
  useKeepContentsVisible(navigation, current, preferences.navigation);
  const unitsByLogicalId = useMemo(() => orderedTargets(articles), [articles]);
  const articlesByNumber = useMemo(() => Object.fromEntries(articles.map((article) => [article.articleNumber, article.id])), [articles]);
  const sentenceKinds = useMemo(() => new Set(outline?.kinds.filter(
            (kind) => kind.segmentation === 'sentence' && !kind.mayHoldChildren).map((kind) => kind.kindCode)), [outline]);
  const flowing = preferences.presentation === 'flowing' || (preferences.presentation === 'source' && outline?.kinds.some(
        (kind) => sentenceKinds.has(kind.kindCode) && kind.presentation === 'concatenated'));
  function readerHref(id: string) { return jurisdictionId ? `/jurisdictions/${jurisdictionId}/versions/${id}` : `/countries/${code}/versions/${id}`; }

  useLayoutEffect(() => {
    const previous = anchor.current; anchor.current = null;
    if (previous?.element.isConnected) window.scrollBy?.(0, previous.element.getBoundingClientRect().top - previous.top);
  }, [preferences]);
  useEffect(() => {
    if (typeof IntersectionObserver === 'undefined') return;
    const visible = new Set<Element>();
    const observer = new IntersectionObserver(
      (entries) => {
      for (const entry of entries) { if (entry.isIntersecting) visible.add(entry.target); else visible.delete(entry.target); }
      const first = [...visible].sort((a, b) => a.getBoundingClientRect().top - b.getBoundingClientRect().top)[0];
      if (first) setCurrent(first.id);
    }, { rootMargin: `-${readingArea.top}px 0px -${readingArea.bottom}px 0px`, threshold: [0, 0.1, 0.5] });
    for (const article of articles) { const node = document.getElementById(article.id); if (node) observer.observe(node); }
    return () => observer.disconnect();
  }, [articles, readingArea]);
  useEffect(() => {
    function reveal() {
      let target: string;
      try { target = decodeURIComponent(location.hash.slice(1)); } catch { return; }
      if (!target || target === initialPassage?.legacyId) target = initialPassage?.id ?? target;
      if (!target) return;
      const article = articles.find(
        (article) => target === article.id || target === 'unit-' + article.id || containsOccurrence(article.content ?? [], target));
      if (article) { setCurrent(article.id); setExpanded((old) => old.has(article.id) ? old : new Set([...old, article.id])); }
      requestAnimationFrame(() => document.getElementById(target)?.scrollIntoView?.({ block: 'start' }));
    }
    reveal(); window.addEventListener('hashchange', reveal);
    return () => window.removeEventListener('hashchange', reveal);
  }, [articles, initialPassage]);
  useEffect(() => {
    if (panel === 'search') searchInput.current?.focus({ preventScroll: true });
  }, [panel]);
  useEffect(() => {
    const frame = requestAnimationFrame(() => {
      matches.current = documentRef.current ? findReaderText(documentRef.current, query) : [];
      setMatchCount(matches.current.length); setMatchIndex(0); highlightReaderMatches(matches.current, 0);
    });
    return () => { cancelAnimationFrame(frame); clearReaderHighlights(); };
  }, [query, articles, depth, expanded, shownOutline]);
  useEffect(() => {
    if (!menu && !panel) return;
    function outside(event: PointerEvent) { if (event.target instanceof Element && !event.target.closest('[data-reader-menu]')) setMenu(null); }
    function escape(event: KeyboardEvent) {
      if (event.key !== 'Escape') return;
      const active = menu ?? panel; setMenu(null); setPanel(null);
      viewer.current?.querySelector<HTMLElement>(`[data-reader-trigger="${active}"]`)?.focus({ preventScroll: true });
    }
    document.addEventListener('pointerdown', outside); document.addEventListener('keydown', escape);
    return () => { document.removeEventListener('pointerdown', outside); document.removeEventListener('keydown', escape); };
  }, [menu, panel]);

  function updatePreferences(update: Partial<ReaderPreferences>) {
    const boundary = sticky.current?.getBoundingClientRect().bottom ?? 0;
    const element = [...(documentRef.current?.querySelectorAll<HTMLElement>('p, [id]') ?? [])].find((node) => node.getBoundingClientRect().top >= boundary);
    if (element) anchor.current = { element, top: element.getBoundingClientRect().top };
    saveReaderPreferences({ ...preferences, ...update });
  }
  function togglePanel(next: typeof panel) { setPanel(panel === next ? null : next); setMenu(null); }
  function goMatch(step: number) {
    if (!matches.current.length) return;
    const index = (matchIndex + step + matches.current.length) % matches.current.length;
    setMatchIndex(index); highlightReaderMatches(matches.current, index); matches.current[index].element.scrollIntoView?.({ block: 'center' });
  }
  function tool(name: NonNullable<typeof panel>, icon: ReaderIconName, label: string) {
    return <button type="button" className={styles.tool} aria-label={label} data-reader-trigger={name} aria-expanded={panel === name} aria-controls={panel === name ? 'reader-' + name : undefined} onClick={() => togglePanel(name)}><ReaderIcon name={icon} /><span className={name === 'wiki' ? undefined : name === 'search' || name === 'compare' ? styles.contextToolName : styles.toolName}>{label}</span></button>;
  }
  function renderNode(node: OrderedNode, element: OrderedNodeElement) {
    return cloneElement(element, { tabIndex: -1, className: [element.props.className, sentenceKinds.has(node.kind) ? styles.sentence : undefined].filter(Boolean).join(' ') });
  }
  const owner = jurisdictionId ? `/jurisdictions/${jurisdictionId}` : `/countries/${code}`;
  const historyLink = context ? context.historyHref ?? historyHref(owner, context.constitutionId, {kind: 'version',id:versionId,href:readerHref(versionId),label:context.versionLabel}) : undefined;
  return { historyLink, code, versionId, articles, outline, canEditTitles, language, changeByArticle, unchangedSinceLabel, context, breadcrumbs, wiki, details, editorial, notices, footer, notes, endnotes, backlinks, actionIndex, t, viewer, sticky, documentRef, searchInput, navigation, preferences, panel, setPanel, menu, setMenu, query, setQuery, matchCount, matchIndex, shownOutline, max, labels, depth, setDepth, expanded, setExpanded, current, setCurrent, unitsByLogicalId, articlesByNumber, sentenceKinds, flowing, readerHref, updatePreferences, togglePanel, goMatch, tool, renderNode };
}

type ReaderSurfaceModel = ReturnType<typeof useReaderSurface>;

/** Preserve the original ReaderSurface boundary and call presentation helpers without adding React components. */
function ReaderSurface(props: Parameters<typeof useReaderSurface>[0]) {
  return renderReaderSurface(useReaderSurface(props));
}

function readerSearch({ panel, t, searchInput, query, setQuery, matchCount, matchIndex, goMatch, setPanel }: ReaderSurfaceModel) {
  if (panel !== 'search') return null;
  return <div className={styles.search} id="reader-search">
    <input type="search" ref={searchInput} aria-label={t(copy.findLabel)} placeholder={t(copy.findPlaceholder)} value={query} onChange={(event) => setQuery(event.target.value)} onKeyDown={(event) => { if (event.key === 'Enter') { event.preventDefault(); goMatch(event.shiftKey ? -1 : 1); } }} />
    <output aria-live="polite">{query ? matchCount ? `${matchIndex + 1} ${t(copy.of)} ${matchCount} ${t(copy.matches)}` : t(copy.noMatches) : t(copy.enterQuery)}</output>
    <button type="button" className={styles.tool} aria-label={t(copy.previousMatch)} disabled={!matchCount} onClick={() => goMatch(-1)}><ReaderIcon name="up" /></button>
    <button type="button" className={styles.tool} aria-label={t(copy.nextMatch)} disabled={!matchCount} onClick={() => goMatch(1)}><ReaderIcon name="down" /></button>
    <button type="button" className={styles.tool} aria-label={t(copy.closeSearch)} onClick={() => { setPanel(null); setQuery(''); }}><ReaderIcon name="close" /></button>
  </div>;
}

function articleMetadata({ changeByArticle, unchangedSinceLabel, t }: ReaderSurfaceModel, article: ArticleSummary) {
  const change = changeByArticle[article.articleNumber];
  if (change) return <Badge tone={changeTypeTone(change)}><T value={changeTypeMessage(change)} /></Badge>;
  return <span>{unchangedSinceLabel ? `${t(ui.readerDynamic.unchangedSince)} ${unchangedSinceLabel}` : t(ui.readerDynamic.unchanged)}</span>;
}

/** Keep the reader shell, slots and document in their existing DOM and React positions. */
function renderReaderSurface(model: ReaderSurfaceModel) {
  const { historyLink, code, versionId, articles, outline, canEditTitles, language, context, breadcrumbs, editorial, notices, footer, notes, endnotes, backlinks, actionIndex, t, viewer, sticky, documentRef, navigation, preferences, panel, shownOutline, max, depth, expanded, setExpanded, current, setCurrent, unitsByLogicalId, articlesByNumber, flowing, readerHref, renderNode } = model;
  return <ReaderActions index={actionIndex}><PageChromeSurface className={styles.viewer} ref={viewer} style={{ '--constitution-font-size': preferences.size + 'px' } as React.CSSProperties}>
    <SearchReturnLink />
    {breadcrumbs ? <PageBreadcrumbs>{breadcrumbs}</PageBreadcrumbs> : null}
    <PageMenuFrame ref={sticky}>
      {readerToolbar(model)}
      {readerSearch(model)}
      {context ? <section id="reader-compare" hidden={panel !== 'compare'} aria-label={t(copy.compareVersions)}><ReaderComparison constitutionId={context.constitutionId} publications={context.publications} viewedVersionId={versionId} readerHref={readerHref} comparisonHref={context.comparisonHref} active={panel === 'compare'} /></section> : null}
      {panel === 'edit' ? <section className={styles.editorial} id="reader-edit">{editorial}</section> : null}
    </PageMenuFrame>
    {readerWiki(model)}
    <PageContentsLayout expanded={preferences.navigation} navigationId="reader-contents" navigationRef={navigation} navigation={
      <PageContentsNavigation label={t(copy.contents)} title={t(copy.inConstitution)} currentId={current} onSelect={setCurrent}
        items={articles.map((article) => ({ id: article.id, href: '#unit-' + article.id, label: articleHeading(outline, { ...article, title: '' }) || articleHeading(outline, article), description: article.title }))}>
        {notes.length ? <><hr /><a href="#reader-footnotes">{t(copy.footnotes)}<span>{notes.length}</span></a></> : null}
      </PageContentsNavigation>
    }>
      <PageContentsBody><ReaderDocument
              indentation={preferences.indentation}
              guides={preferences.guides}
              className={styles.document} ref={documentRef} data-boundaries={flowing && preferences.boundaries}>
        <header className={styles.title} data-reader-chrome>{context ? <><div className={styles.eyebrow}>{context.jurisdictionName}</div><h1>{context.title}</h1><p>{context.versionLabel}{language ? ' · ' + language : ''}</p><span className={styles.status}><ReaderIcon name="check" />{t(copy.published)} · {t(copy.readingView)}</span></> : null}{notices}</header>
        <ol className={[styles.articles, 'version-articles'].join(' ')} lang={language}>{articles.map((article) => {
          const shown = expanded.has(article.id) ? max : depth, includeText = shown >= max;
          const nodes = clipNodes(article.children ?? [], outline, shown), open = nodes.length > 0 || includeText;
          return <ReaderArticle id={article.id} key={article.id} heading={articleHeading(outline, article)} headingContent={<ConstitutionArticleHeading article={article} outline={outline} />} expanded={open} onToggle={depth < max ? () => setExpanded(old => { const next = new Set(old); if (next.has(article.id)) next.delete(article.id); else next.add(article.id); return next; }) : undefined}
            historyHref={context && historyLink ? historyLink + '&passage=' + encodeURIComponent(article.logicalId ?? article.id) + '&sourceVersion=' + encodeURIComponent(versionId) + '&sourceAnchor=' + encodeURIComponent(article.id) : undefined}
            metadata={articleMetadata(model, article)}>
            {open ? <ConstitutionText article={article} entries={article.content == null ? undefined : clipOrderedEntries(article.content, shownOutline, shown)} nodes={nodes} body={includeText && !nodes.length ? article.body : null} showHeading={false} rootAnchor={false} outline={shownOutline} lang={language} canEditTitles={canEditTitles} returnTo={readerHref(versionId)} crossRefs={{ code, versionId, articlesByNumber, unitsByLogicalId, footnotes: notes }} hideFootnotes renderNode={renderNode} /> : null}
          </ReaderArticle>;
        })}</ol>
        {endnotes.length ? <section id="reader-footnotes" aria-label={t(copy.footnotes)}><ConstitutionFootnotes entries={endnotes} outline={outline} indexedBacklinks={backlinks} /></section> : null}
        <footer className={styles.footer} data-reader-chrome>{footer ?? <span>{articles.length}{" "} <T value={articles.length === 1 ? ui.remainingStatus.unitSingular : ui.remainingStatus.unitPlural} /></span>}<a className={styles.textAction} href={articles[0] ? '#unit-' + articles[0].id : '#main-content'}><ReaderIcon name="up" />{t(copy.backBeginning)}</a></footer>
      </ReaderDocument></PageContentsBody>
    </PageContentsLayout>
  </PageChromeSurface></ReaderActions>;
}

/** Render menu controls and preference selectors using the same model callbacks and native details elements. */
function readerToolbar(model: ReaderSurfaceModel) {
  const { historyLink, t, preferences, updatePreferences, tool, context, editorial, panel, togglePanel, details, menu, setMenu, sentenceKinds, flowing, depth, setDepth, setExpanded, labels } = model;
  return <PageMenuBar compact className={styles.toolbar} role="toolbar" label={t(ui.accessibility.readingOptions)}>
        <button type="button" className={styles.tool} aria-label={t(preferences.navigation ? copy.hideContents : copy.showContents)} aria-expanded={preferences.navigation} aria-controls="reader-contents" onClick={() => updatePreferences({ navigation: !preferences.navigation })}><ReaderIcon name="contents" /><span className={styles.toolName}>{t(copy.contents)}</span></button>
        <PageMenuDivider />
        <button type="button" className={styles.tool} aria-pressed={!panel} aria-label={t({en:'Read',de:'Lesen'})} onClick={() => togglePanel(null)}><ReaderIcon name="book" /><span className={styles.toolName}><T value={{en:'Read',de:'Lesen'}} /></span></button>
        {context ? tool('wiki', 'wiki', t(copy.wiki)) : null}
        {historyLink ? <a className={styles.tool} href={historyLink} aria-label={t({en:'History',de:'Geschichte'})}><ReaderIcon name="history" /><span className={styles.toolName}><T value={{en:'History',de:'Geschichte'}} /></span></a> : null}
        <div className={styles.actions}>
          {tool('search', 'search', t(copy.find))}
          <ReaderTranslationControl />
          {context ? tool('compare', 'compare', t(copy.compare)) : null}
          {editorial ? <button type="button" className={styles.tool} aria-label={t(ui.countries.code.versions.versionid.page.editThisConstitution)} aria-expanded={panel === 'edit'} data-reader-trigger="edit" aria-controls={panel === 'edit' ? 'reader-edit' : undefined} onClick={() => togglePanel('edit')}><ReaderIcon name="edit" /><span className={styles.contextToolName}>{t(copy.edit)}</span></button> : null}
          {details ? <details className={styles.menuWrap} data-reader-menu open={menu === 'details'}><summary role="button" className={styles.tool} aria-label={t(copy.details)} aria-expanded={menu === 'details'} data-reader-trigger="details" onClick={event => { event.preventDefault(); setMenu(menu === 'details' ? null : 'details'); }}><ReaderIcon name="details" /><span className={styles.toolName}>{t(copy.details)}</span></summary><div className={styles.menu}>{details}</div></details> : null}
          <details className={styles.menuWrap} data-reader-menu open={menu === 'preferences'}><summary role="button" className={styles.tool} aria-label={t(copy.preferences)} aria-expanded={menu === 'preferences'} data-reader-trigger="preferences" onClick={event => { event.preventDefault(); setMenu(menu === 'preferences' ? null : 'preferences'); }}><ReaderIcon name="settings" /></summary>
            <div className={styles.menu}><ReadingPreferenceControls value={preferences} onChange={updatePreferences}>
              {sentenceKinds.size ? <><label>{t(copy.presentation)}<select value={preferences.presentation} onChange={(event) => updatePreferences({ presentation: event.target.value as ReaderPreferences['presentation'] })}><option value="source">{t(copy.originalLayout)}</option><option value="flowing">{t(copy.flowing)}</option><option value="lines">{t(copy.lines)}</option></select></label>{flowing ? <label className={styles.check}><input type="checkbox" checked={preferences.boundaries} onChange={(event) => updatePreferences({ boundaries: event.target.checked })} />{t(copy.boundaries)}</label> : null}</> : null}
              <label>{t(copy.detailLevel)}<select aria-label={t(copy.detailLevel)} value={depth} onChange={(event) => { setDepth(Number(event.target.value)); setExpanded(new Set()); }}>{labels.map((label, i) => <option key={i} value={i + 1}>{label}</option>)}</select></label>
            </ReadingPreferenceControls></div>
          </details>
        </div>
      </PageMenuBar>;
}

/** Keep the Wiki panel optional and restore focus through the original reader trigger after closing. */
function readerWiki({ historyLink, context, panel, t, setPanel, viewer, wiki }: ReaderSurfaceModel) {
  return context && panel === 'wiki' ? <WikiPanel id="reader-wiki" title={t(copy.about)} onClose={() => { setPanel(null); viewer.current?.querySelector<HTMLElement>('[data-reader-trigger="wiki"]')?.focus({ preventScroll: true }); }} actions={<>{context.overviewHref ? <a href={historyLink?historyLink+'&view=wiki':context.overviewHref}>{t(copy.fullWiki)}</a> : null}{context.editWikiHref ? <a href={context.editWikiHref}>{t(copy.editWiki)}</a> : null}</>}>{wiki ?? <p>{t(context.wikiState === 'unavailable' ? copy.wikiUnavailable : copy.noWiki)}</p>}</WikiPanel> : null;
}

function containsOccurrence(entries: import('../../lib/api').OrderedEntry[], target: string): boolean {
  return entries.some(
    (entry) => entry.occurrenceId === target || 'fn-' + entry.occurrenceId === target ||
    entry.references?.some(
        (reference) => 'ref-' + reference.logicalId === target) || Boolean(entry.node && (entry.node.occurrenceId === target || containsOccurrence(entry.node.content, target))));
}
