# UI templates and spacing

The gateway uses React components and vanilla CSS Modules. No styling or template framework is required. Route components retain data loading and actions; templates own presentation and remain compatible with server-rendered public content and client editor components.

## Choose a page template

Import from `apps/gateway-web/app/components/layout/templates.tsx`.

| Template | Use for | Slots |
| --- | --- | --- |
| `FocusedPage` | Authentication, verification, consent and simple status pages | Header, notices, content |
| `SettingsPage` | Account, setup, site configuration | Header, notices, navigation, content |
| `CollectionPage` | Discovery, queues, document lists, search and history | Header, notices, content |
| `ReaderPage` | Legal text, contextual articles, comparison and source documents | Header, notices, content |
| `WorkspacePage` | Editing, review, import and constitution configuration | Header, notices, content |

`width="reading"` limits the page to the reading measure; `width="content"` uses the site maximum. Settings and collection/workspace templates default to content width. Focused and reader templates default to reading width. Full constitution readers use `PageMain` with the `VersionReader` page class and `data-template="reader"`. `VersionReader` owns the continuous document, sticky toolbar, independently scrolling contents, contextual panels and floating footnote drawer; routes provide the published content and permission-checked slots. Individual unit and comparison pages retain `ReaderPage` and the shared renderer. `WorkspaceLayout` owns editor columns. The amendment workspace composes shared PageChrome with task views and keeps revision history in its own view. `FilterLayout` owns the responsive filter/results split. Each page has one `main#main-content`, one page heading and the existing skip-link target.

```tsx
<SettingsPage
  header={<PageHeader title="Account" />}
  navigation={<nav aria-label="On this page"><a href="#preferences">Preferences</a></nav>}
  notices={saved ? <Alert tone="success">Saved.</Alert> : null}
>
  <Card id="preferences">
    <Section title="Preferences">
      <Stack as="form" action={savePreferences}>
        <Input name="displayName" label="Display name" help="Shown beside your contributions." />
        <Button>Save</Button>
      </Stack>
    </Section>
  </Card>
</SettingsPage>
```

Use existing localized messages for product text. Navigation is a slot so route-specific permissions, destinations and translated landmark labels stay with their owner. Empty notices do not reserve vertical space. Templates do not implement routing lifecycle behavior and are unrelated to Next.js `template.tsx` files.

## Spacing ownership

The global stylesheet is in the `base` cascade layer; scoped structural layout rules take precedence over base margins regardless of stylesheet order. Typography defaults stay in the base layer at low specificity so the hero heading, legal-text editing font and larger MFA code font retain their intended variants. Print-specific module rules preserve hidden action groups.

Runtime tokens live only in `apps/gateway-web/app/styles/tokens.css`, imported by the root layout. The historical prototype token file imports that source instead of copying it.

The shared visual language follows the constitution viewer: warm near-white paper, white surfaces, muted green accents, restrained shadows and regular-weight Georgia headings. Constitutional text uses the same serif face at `1.0625rem / 1.85`; navigation, forms, metadata and actions retain the system sans-serif face. `--font-heading`, `--weight-heading` and `--weight-ui-emphasis` keep page headings and interface emphasis consistent. Authored bold text retains its semantic emphasis. Status and diff colors use subdued but distinct foreground/background pairs, and keyboard focus keeps a contrasting amber outline.

| Token / layout gap | Value | Relationship |
| --- | --- | --- |
| `--gap-related` / `related` | 8px | Label, control, help, error |
| `--gap-control` / `control` | 12px | Peer controls and wrapping actions |
| `--gap-field` / `field` | 16px | Separate fields and panel content |
| `--gap-card` / `card` | 24px | Cards and related subsections |
| `--gap-section` / `section` | 32px | Major sections |

Use `Stack`, `Inline`, `Grid` and `Section` from `components/layout/Layout.tsx`. `Stack` defaults to field spacing; `Inline` wraps at control spacing; `Grid` defaults to three columns on desktop, two on tablet and one on phones. Set `columns={2}` for a two-column maximum. Keep `as` set to the correct semantic element (`form`, `fieldset`, `ol`, `ul`, etc.). For focus/measurement refs, pass `elementRef` to the native element.

The parent layout owns **sibling gaps** and resets its direct children's vertical margins. Cards/panels own **internal padding**, with no external margin. Fields own **label/control/help/error spacing**, with no external margin. An outer section can wrap a group of cards in `Stack gap="card"`. Avoid a second margin for a relationship already owned by `gap`. Do not apply these resets within authored constitution text; the shared renderer retains its legal typography and nested structure.

`Input`, `Select` and `TextArea` accept `help` and `error`, associate them with the native control and preserve existing `aria-describedby` references. Error content marks the field invalid. Prefer an explicit id or a unique field name; a generated id supports unnamed controls. Fields remain native controls with visible keyboard focus and the existing 44px target. Group native labels and controls in a shared field rather than making them separate items in a form stack.

Alignment is part of the layout contract. `Inline align="end"` aligns form controls along their bottom edge; `start`, `center` and `baseline` cover other action groups. Card grids stretch their siblings to the same row height. `Grid variant="form" columns={2}` uses shared label/control/message tracks so a wrapped label or help message does not move one input out of line with its neighbor. Page-header actions align at the top on desktop and move to a separate row on smaller screens. Template content and its cards retain shared left/right edges.

## Responsive behavior and verification

Use the established 640px and 1024px breakpoints. Keep `min-width: 0`, flexible tracks and wrapping action rows so long German text and nested editors reflow. Add an exception only for a distinct content requirement, scoped to that component.

Run gateway tests, typecheck, lint, build and the browser suite. `e2e/templates.spec.ts` verifies that one changed gap token produces the same measured gap across the three settings templates at 320/820/1440px in both languages. `ui-review.spec.ts` visits all route/state fixtures, checks overflow/landmarks/axe, and captures EN/DE at 390/820/1440px. Inspect snapshot changes using the pinned Playwright Linux image before committing baselines. A successful screenshot alone does not verify save/review/publication behavior; retain the existing journey and real-stack checks.

## Country directory hierarchy

Country and jurisdiction directories use `FullWidthPage` with the collection template and the scoped `CountryDirectory` surface. `layout/PageChrome` supplies the same edge-to-edge breadcrumbs and menu, menu-item styles, sticky offsets and hideable contents navigation as the continuous reader. The contents list links to national and historical groups, regions and individual constitutions. Its sidebar becomes a compact scrollable panel on narrow screens. Content keeps its own reading measure. Major collection headings use uppercase sans-serif labels with a divider; jurisdiction names use medium-weight sans-serif; all constitution entry titles use the same larger regular serif face. Historical grouping and regional ownership do not remove or compress reading actions. Native disclosures expose comparison, public legal-version history and existing national editorial tools.

The menu's **Wiki** button opens the shared `WikiPanel` used by constitution readers and country/regional directories. Its context label, close control, heading, body typography and action links come from one component. Wiki content expands in normal page flow below the sticky menu and uses the page scrollbar. `directoryWikiPanel` supplies each place's published content and explicit **Edit wiki** or **Review wiki** entry. `wiki-routing` preserves country, regional and constitutional ownership across editing, revision history and the public return link. Draft saving and publication remain separate actions.

`WikiContent` is the common content template for published pages, draft previews and historical revisions. It owns the summary, body, before/after image placement, sources and text typography. `WikiEditorTemplate` is the common view for all wiki owners: Content / Sources & media / History task tabs, rich text with Undo/Redo and inline pinned document citations, private draft saving, publication review and revision history. Its toggleable right pane and Open viewer use the actual Wiki viewer; saves retain mounted controls in place. See [the workspace contract](wiki-editor-workspace.md) for retention, grammar and pins. It can render within the constitution editor or in a standalone named workspace. `WikiWorkspace` retains loading, owner validation, permissions, routing and command selection; the template receives these as data and actions. Keep owner-specific markup out of the route pages.

The continuous reader and Wiki use the same labelled Languages icon with a keyboard/hover tooltip. The reader places the icon beside Find in the reading toolbar. `WikiPanel` supplies a header control slot beside Close; standalone Wiki sections align it at their upper-right edge. The shared translation controller retains authentication, provider availability, progress/errors and exact source restoration. Other content translation controls retain their full labels.

## Amendment workspace and evidence

The editorial inbox and its focused session/source views use `editor/EditorDeskFrame` with the shared PageChrome collection/workspace shell. `EditorQueueBar` is reused by individual imports inside their existing measured toolbar frame. Queue navigation remains visible after opening work, and the context toggle hides its retained pane without unmounting fields. Search and progressive filters belong to the inbox; library/history links keep their global or constitution context. See [the inbox workspace contract](editor-inbox-workspace.md).

The central `/documents` library uses `FullWidthPage`, `PageChromeSurface`, the
shared sticky `PageMenuFrame`/`PageMenuBar`, and measured header/menu offsets.
Library actions and the project-folder toggle live in that toolbar. Selecting a
record opens a nonmodal bottom drawer, resizable by pointer or keyboard on desktop
and nearly full-height on phones. Close/Escape hides it without unmounting draft
fields; changing records still requires explicit discard for unsaved changes.
The list does not move when details open. Generic tags live in document details;
folder backing tags are not duplicated in the sidebar. Bulk organization retains
keyboard/touch alternatives and Undo after partial completion. Pending record
loads disable the outgoing form so late reads cannot discard edits entered while
loading. Internal BibTeX preservation fields stay outside product forms.
Folder import and complete-folder export accompany whole-library actions.

The amendment route uses WorkspacePage and shared PageChrome with task views. Its current draft form stays mounted when opening Documents, Review or History. The constitution-wide version selector belongs to the amendment; exact passage controls only select locations inside that pair. `editor/PassageComparison` owns bounded wording differences and source/reference disclosure for both amendment records and difference review. Rich source formatting uses OrderedContentTree inside ConstitutionDocument with per-comparison anchor prefixes.

`editor/documents/DocumentManagerTemplate` is shared by the continuous constitution editor, constitution settings and amendment editor. It owns the peer upload/select actions and forms. The server DocumentLinks loader and client DocumentManager adapter retain target/scope and command ownership. Attachments update in place without refreshing the text editor. The gateway command route retains authentication and trusted-origin checks; document-service atomically creates, uploads, attaches and records an idempotent operation receipt in its own database.

## Embedded document evidence

Use `components/documents/DocumentAttachmentTemplate` for compact browsing and uploads; existing constitution/amendment adapters use it automatically. File and title are immediate; optional bibliography is progressively disclosed. Historical revision choice lives under Citation options. Shared creator fields also serve the central inspector. The component does not render nested forms or add its controls to a host form's native validation. See `document-attachment-template.md` and `$verfassung-document-attachments` for callback contracts, pins and future lifecycle adapters.
## Constitution structure workspace

`admin/constitutions/StructureWorkspaceTemplate` re-exports `StructureWorkspaceFrame`: full-width viewer chrome, the left overview toggle and Details / Structure / Documents / Review / History tabs shared by all three constitution setup routes. `OutlineWorkspace` supplies hierarchy navigation, selected-level fields and the live reader preview as slots. Presets live within Structure; Documents stays mounted outside each owner form. `OutlineEditor` retains creation and Catalog impact/save commands; `SetupProposalReview` supplies read-only structural permissions and Ingestion review commands. Source/identity, documents and history are workflow slots. Add common controls here rather than a third route-specific form. See [the workspace contract](constitution-structure-workspace.md).

`ConstitutionDocument` owns hierarchy spacing and vertical guides through `--constitution-hierarchy-inset`. A child guide aligns with the parent's text start. `HierarchyViewOptions` supplies the two conditional controls to the viewer and editor; `DocumentView` connects editor surfaces to the shared preference store. Reader and Preview use the `reader` scope; working text uses `editor`. These are display preferences and never draft operations. Keep metadata explanations in setup previews; public constitutional wording remains plain authored content.

## Shared editorial, import and search collections

`layout/WorkCollection` is the common presentation source for Editor, Imports and Search.
It owns the measured full-width frame/menu, normal/compact heading, retained
context layout/toggle, search/filter disclosure, grouped lists and row/action
layout. `EditorDeskFrame` adapts editor navigation and return memory; `/import`
uses the same frame for Overview/New import and the same context layout for
creation guidance. Neither adapter copies the other's CSS. Country grouping can
contain a constitution section (Editor) or direct import/package rows (Imports).
Complete next-action labels and arrows move together when a row reflows.

Commands, permissions, status interpretation, pagination/filter state, draft
retention and owner identity stay with their domains. The specialised existing
import review/source-comparison and structure viewers remain authoritative.
See [the contract and URL migration](import-collection-workspace.md).

Public Search uses the same frame, header, measured menu and context toggle.
Its query submission, progressive filters, server pagination and published
passage preview remain Search-owned. See [the Search workspace contract](search-workspace.md).
