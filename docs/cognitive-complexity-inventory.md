# Cognitive complexity before adopting the 15-point limit

At revision `1a0a690`, 100 functions scored above 15. The adoption refactor brought every function within the limit. The source links below point to the original revision.

| Score | Kotlin | TypeScript/JavaScript | Total |
| ---: | ---: | ---: | ---: |
| 20 | 2 | 15 | 17 |
| 19 | 4 | 19 | 23 |
| 18 | 4 | 10 | 14 |
| 17 | 3 | 13 | 16 |
| 16 | 1 | 29 | 30 |
| **Total** | **14** | **86** | **100** |

The Kotlin scan applied the detekt 1.23.8 scoring source to 413 files and 2,752 functions. Two cached Kotlin parser versions (1.9.24 and 2.4.0) returned identical findings. All Kotlin files also met the 100-point file limit.

For TypeScript and JavaScript, the [CI report for this revision](https://github.com/julianhoelz94/Verfassung/actions/runs/44067644657) scored 9,668 functions across 712 files with SonarJS 2.0.4. Of the 86 functions above 15, 65 are in the gateway application or its libraries, and 21 are in its end-to-end tests and fixtures.

## Kotlin

| Score | Function | Source |
| ---: | --- | --- |
| 20 | `build` | [editor-service/OrderedSuccessorPlan.kt:12](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/editor-service/src/main/kotlin/com/constitutionatlas/editor/service/OrderedSuccessorPlan.kt#L12) |
| 20 | `validate` | [identity-service/IdentitySettingsService.kt:100](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/identity-service/src/main/kotlin/com/constitutionatlas/identity/service/IdentitySettingsService.kt#L100) |
| 19 | `remapTargets` | [editor-service/DraftReplayStep.kt:80](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/editor-service/src/main/kotlin/com/constitutionatlas/editor/service/DraftReplayStep.kt#L80) |
| 19 | `validate` | [editor-service/DraftReplayValidation.kt:33](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/editor-service/src/main/kotlin/com/constitutionatlas/editor/service/DraftReplayValidation.kt#L33) |
| 19 | `missing` | [identity-service/SetupService.kt:107](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/identity-service/src/main/kotlin/com/constitutionatlas/identity/setup/SetupService.kt#L107) |
| 19 | `errors` | [ingestion-service/ImportMetadataValidation.kt:10](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/ingestion-service/src/main/kotlin/com/constitutionatlas/ingestion/service/ImportMetadataValidation.kt#L10) |
| 18 | `decode` | [document-service/BibtexCodec.kt:47](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/document-service/src/main/kotlin/com/constitutionatlas/document/service/BibtexCodec.kt#L47) |
| 18 | `create` | [document-service/EditorDocumentService.kt:42](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/document-service/src/main/kotlin/com/constitutionatlas/document/service/EditorDocumentService.kt#L42) |
| 18 | `replace` | [editor-service/DraftReplayText.kt:10](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/editor-service/src/main/kotlin/com/constitutionatlas/editor/service/DraftReplayText.kt#L10) |
| 18 | `entries` | [platform/OrderedContent.kt:113](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/platform/src/main/kotlin/com/constitutionatlas/platform/OrderedContent.kt#L113) |
| 17 | `append` | [catalog-service/ProvisionLifecycleService.kt:32](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/catalog-service/src/main/kotlin/com/constitutionatlas/catalog/service/ProvisionLifecycleService.kt#L32) |
| 17 | `validImageDimensions` | [document-service/ImageValidation.kt:22](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/document-service/src/main/kotlin/com/constitutionatlas/document/service/ImageValidation.kt#L22) |
| 17 | `translateBatch` | [identity-service/ContentTranslationService.kt:76](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/identity-service/src/main/kotlin/com/constitutionatlas/identity/service/ContentTranslationService.kt#L76) |
| 16 | `walk` | [catalog-service/SettingsImpactRules.kt:21](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/services/catalog-service/src/main/kotlin/com/constitutionatlas/catalog/client/SettingsImpactRules.kt#L21) |

## TypeScript and JavaScript

| Score | Function | Source |
| ---: | --- | --- |
| 20 | `OutlineWorkspace` | [app/admin/constitutions/StructureWorkspaceTemplate.tsx:50](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/constitutions/StructureWorkspaceTemplate.tsx#L50) |
| 20 | `transitionImportAction` | [app/admin/import/actions.ts:59](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/import/actions.ts#L59) |
| 20 | `AdminLegalPage` | [app/admin/legal/\[key\]/page.tsx:20](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/legal/%5Bkey%5D/page.tsx#L20) |
| 20 | `IdentitySettingsPage` | [app/admin/settings/page.tsx:24](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/settings/page.tsx#L24) |
| 20 | `index` | [app/components/ConstitutionText.tsx:486](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/ConstitutionText.tsx#L486) |
| 20 | `ConstitutionViewer` | [app/components/history/ConstitutionViewer.tsx:36](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/history/ConstitutionViewer.tsx#L36) |
| 20 | `handleKeyDown` | [app/editor/ContinuousCanvas.tsx:332](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ContinuousCanvas.tsx#L332) |
| 20 | `ImportReview` | [app/editor/ImportReview.tsx:66](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ImportReview.tsx#L66) |
| 20 | `PublishForm` | [app/editor/PublishForm.tsx:198](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/PublishForm.tsx#L198) |
| 20 | `SourceEvidenceWorkspace` | [app/editor/SourceEvidenceWorkspace.tsx:35](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/SourceEvidenceWorkspace.tsx#L35) |
| 20 | `JurisdictionVersionPage` | [app/jurisdictions/\[id\]/versions/\[versionId\]/page.tsx:23](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/jurisdictions/%5Bid%5D/versions/%5BversionId%5D/page.tsx#L23) |
| 20 | `response` | [e2e/fixtures/country-directory.mjs:86](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/country-directory.mjs#L86) |
| 20 | `ensureAmendments` | [e2e/fixtures/prepopulate.mjs:225](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/prepopulate.mjs#L225) |
| 20 | `setupCommand` | [lib/ingestion-api.ts:191](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/ingestion-api.ts#L191) |
| 20 | `draftDifferences` | [lib/structured-editor.ts:263](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/structured-editor.ts#L263) |
| 19 | `OutlineEditor → OutlineWorkspace render callback` | [app/admin/constitutions/OutlineEditor.tsx:235](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/constitutions/OutlineEditor.tsx#L235) |
| 19 | `MailSettings` | [app/admin/settings/MailSettings.tsx:14](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/settings/MailSettings.tsx#L14) |
| 19 | `GET` | [app/api/edge-rate-limit/route.ts:12](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/api/edge-rate-limit/route.ts#L12) |
| 19 | `ConstitutionText` | [app/components/ConstitutionText.tsx:91](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/ConstitutionText.tsx#L91) |
| 19 | `pair` | [app/components/DiffConstitutionText.tsx:220](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/DiffConstitutionText.tsx#L220) |
| 19 | `renderReaderSurface → articles.map callback` | [app/components/VersionReader.tsx:188](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/VersionReader.tsx#L188) |
| 19 | `historyEvent` | [app/components/history/ConstitutionHistoryPage.tsx:510](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/history/ConstitutionHistoryPage.tsx#L510) |
| 19 | `DocumentLibrary` | [app/documents/DocumentLibrary.tsx:37](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/documents/DocumentLibrary.tsx#L37) |
| 19 | `AmendmentsPage` | [app/editor/amendments/page.tsx:52](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/amendments/page.tsx#L52) |
| 19 | `POST` | [app/editor/documents/command/route.ts:61](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/documents/command/route.ts#L61) |
| 19 | `renderStructuredEditor` | [app/editor/structured-editor-presentation.tsx:103](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/structured-editor-presentation.tsx#L103) |
| 19 | `run` | [app/editor/wiki/useWikiWorkspace.ts:292](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/wiki/useWikiWorkspace.ts#L292) |
| 19 | `sitemap` | [app/sitemap.ts:6](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/sitemap.ts#L6) |
| 19 | `organizationRoutes` | [e2e/fixtures/document-library.mjs:54](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/document-library.mjs#L54) |
| 19 | `documentDetail` | [e2e/fixtures/document-library.mjs:101](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/document-library.mjs#L101) |
| 19 | `publishedVersion` | [e2e/full/roles.spec.ts:11](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/full/roles.spec.ts#L11) |
| 19 | `respond` | [e2e/mock-api/document-library-routes.mjs:13](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/mock-api/document-library-routes.mjs#L13) |
| 19 | `orderedText` | [lib/ordered-content.ts:21](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/ordered-content.ts#L21) |
| 19 | `walk` | [lib/structured-editor.ts:229](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/structured-editor.ts#L229) |
| 18 | `DiffConstitutionText` | [app/components/DiffConstitutionText.tsx:57](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/DiffConstitutionText.tsx#L57) |
| 18 | `SourceEvidenceNotice` | [app/components/SourceEvidenceNotice.tsx:7](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/SourceEvidenceNotice.tsx#L7) |
| 18 | `renderEditableBibliography` | [app/documents/DocumentInspector.tsx:316](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/documents/DocumentInspector.tsx#L316) |
| 18 | `AmendmentDetailPage` | [app/editor/amendments/\[id\]/page.tsx:180](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/amendments/%5Bid%5D/page.tsx#L180) |
| 18 | `renderFocusedNodes` | [app/editor/structured-editor-presentation.tsx:646](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/structured-editor-presentation.tsx#L646) |
| 18 | `Page → countries.map callback` | [app/page.tsx:97](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/page.tsx#L97) |
| 18 | `libraryResponse` | [e2e/fixtures/editor-documents.mjs:6](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/editor-documents.mjs#L6) |
| 18 | `publishedVersion` | [e2e/full/wiki-recording.spec.ts:24](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/full/wiki-recording.spec.ts#L24) |
| 18 | `parseViewerLocation` | [lib/constitution-viewer.ts:26](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/constitution-viewer.ts#L26) |
| 18 | `indexEntries` | [lib/reader-actions.ts:67](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/reader-actions.ts#L67) |
| 17 | `nodeEntry` | [app/components/ConstitutionText.tsx:920](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/ConstitutionText.tsx#L920) |
| 17 | `SiteHeader` | [app/components/SiteHeader.tsx:53](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/SiteHeader.tsx#L53) |
| 17 | `sourceAttributes` | [app/editor/ArchivedImportSource.tsx:130](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ArchivedImportSource.tsx#L130) |
| 17 | `InboxWorkRow` | [app/editor/EditorInbox.tsx:87](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/EditorInbox.tsx#L87) |
| 17 | `ImportSourceMetadata` | [app/editor/ImportReview.tsx:590](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ImportReview.tsx#L590) |
| 17 | `ImportReviewWorkspace` | [app/editor/ImportReviewWorkspace.tsx:42](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ImportReviewWorkspace.tsx#L42) |
| 17 | `DocumentLinks` | [app/editor/documents/DocumentLinks.tsx:13](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/documents/DocumentLinks.tsx#L13) |
| 17 | `countryDirectoryFixtures` | [e2e/fixtures/country-directory.mjs:2](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/country-directory.mjs#L2) |
| 17 | `Playwright test: creation and import share the responsive workspace in ${locale}` | [e2e/structure-workspace.spec.ts:65](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/structure-workspace.spec.ts#L65) |
| 17 | `assertReviewControls` | [e2e/ui-review.spec.ts:115](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/ui-review.spec.ts#L115) |
| 17 | `netArticleKind` | [lib/compare.ts:213](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/compare.ts#L213) |
| 17 | `throwIfNotOk` | [lib/editor-api.ts:183](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/editor-api.ts#L183) |
| 17 | `importTransitionCode` | [lib/ingestion-api.ts:327](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/ingestion-api.ts#L327) |
| 16 | `SetupProposalReview → OutlineWorkspace render callback` | [app/admin/import/setup/SetupProposalReview.tsx:120](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/admin/import/setup/SetupProposalReview.tsx#L120) |
| 16 | `DiffNodeTree → aligned.map callback` | [app/components/DiffConstitutionText.tsx:424](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/DiffConstitutionText.tsx#L424) |
| 16 | `renderReaderSurface` | [app/components/VersionReader.tsx:166](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/VersionReader.tsx#L166) |
| 16 | `historyControls` | [app/components/history/ConstitutionHistoryPage.tsx:299](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/components/history/ConstitutionHistoryPage.tsx#L299) |
| 16 | `renderHeading` | [app/documents/DocumentInspector.tsx:418](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/documents/DocumentInspector.tsx#L418) |
| 16 | `organize` | [app/documents/DocumentLibrary.tsx:173](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/documents/DocumentLibrary.tsx#L173) |
| 16 | `DocumentsPage` | [app/documents/page.tsx:10](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/documents/page.tsx#L10) |
| 16 | `ImportNotice` | [app/editor/ImportReview.tsx:885](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ImportReview.tsx#L885) |
| 16 | `ImportSelectedHeader` | [app/editor/ImportReviewWorkspace.tsx:289](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/ImportReviewWorkspace.tsx#L289) |
| 16 | `save` | [app/editor/SourceEvidenceWorkspace.tsx:69](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/SourceEvidenceWorkspace.tsx#L69) |
| 16 | `executeDocumentCommand` | [app/editor/documents/command/route.ts:95](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/documents/command/route.ts#L95) |
| 16 | `renderTextContext` | [app/editor/structured-editor-presentation.tsx:1792](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/editor/structured-editor-presentation.tsx#L1792) |
| 16 | `ImportsQueue` | [app/import/ImportWorkspace.tsx:73](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/import/ImportWorkspace.tsx#L73) |
| 16 | `loadImportWorkspace` | [app/import/import-workspace-data.ts:21](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/import/import-workspace-data.ts#L21) |
| 16 | `loginAction` | [app/login/actions.ts:9](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/login/actions.ts#L9) |
| 16 | `LoginPage` | [app/login/page.tsx:26](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/app/login/page.tsx#L26) |
| 16 | `wikiResponse` | [e2e/fixtures/country-directory.mjs:64](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/country-directory.mjs#L64) |
| 16 | `publishFixture` | [e2e/fixtures/prepopulate-import.mjs:15](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/prepopulate-import.mjs#L15) |
| 16 | `verifyTotals` | [e2e/fixtures/prepopulate.mjs:276](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/prepopulate.mjs#L276) |
| 16 | `editorial` | [e2e/fixtures/scenarios/workflows.mjs:6](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/scenarios/workflows.mjs#L6) |
| 16 | `response` | [e2e/fixtures/ui-review.mjs:162](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/fixtures/ui-review.mjs#L162) |
| 16 | `Playwright test: shared import collection retains uploads and filters in ${locale} at ${width}px` | [e2e/import-collection.spec.ts:9](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/import-collection.spec.ts#L9) |
| 16 | `Playwright test: shared import views and retained decisions at ${width}px in ${locale}` | [e2e/import-review-workspace.spec.ts:16](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/import-review-workspace.spec.ts#L16) |
| 16 | `handlePackageRoute` | [e2e/mock-api/import-review-routes.mjs:133](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/mock-api/import-review-routes.mjs#L133) |
| 16 | `handleRecordRoute` | [e2e/mock-api/import-review-routes.mjs:222](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/mock-api/import-review-routes.mjs#L222) |
| 16 | `Playwright test: settings templates share a single responsive spacing owner in ${locale}` | [e2e/templates.spec.ts:68](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/e2e/templates.spec.ts#L68) |
| 16 | `delimitSentences` | [lib/continuous-editor.ts:11](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/continuous-editor.ts#L11) |
| 16 | `outlineUnitDetails` | [lib/outline-preview.ts:9](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/outline-preview.ts#L9) |
| 16 | `originalEntriesText` | [lib/reader-actions.ts:20](https://github.com/julianhoelz94/Verfassung/blob/1a0a6907be7758000ae09b2976b0d4c4ff34cfb8/apps/gateway-web/lib/reader-actions.ts#L20) |
