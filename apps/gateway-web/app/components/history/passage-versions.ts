import {
  listSnapshotUnits,
  type Amendment,
  type AmendmentUnitRef,
  type ArticleSummary,
  type VersionSummary,
} from "../../../lib/api";
import {
  compareIndexedPassages,
  indexPassages,
  type IndexedPassage,
} from "../../../lib/consolidated-comparison";
import { snapshotVersionId } from "../../../lib/reading";
import type { PassageRevision } from "../../../lib/constitution-history";

function scopedSnapshot(articles: ArticleSummary[], passage: string) {
  const index = indexPassages(articles);
  const scoped = new Map<string, IndexedPassage>();
  for (const entry of index.values()) {
    if (entry.id !== passage && !entry.parents.includes(passage)) continue;
    scoped.set(entry.id, entry);
    for (const { target } of entry.entry?.references ?? []) {
      if (target.type !== "footnote" || !target.footnoteId) continue;
      const note = index.get(target.footnoteId);
      if (note?.entry?.format !== "footnote") return null;
      scoped.set(note.id, note);
    }
  }
  // Legacy occurrence IDs cannot identify the same passage in a different edition.
  if (
    !scoped.size &&
    articles.some((article) => article.legacyIdentity || !article.logicalId)
  )
    return null;
  return scoped;
}

/** Compare each published legal revision with its own predecessor, including footnotes cited in that edition. */
export async function loadPassageVersions(
  versions: VersionSummary[],
  passage: string,
  amendments: Amendment[],
  loadUnits = listSnapshotUnits,
) {
  const snapshots = new Map<string, ReturnType<typeof scopedSnapshot>>();
  const revisions = new Map<string, PassageRevision>();
  const passageIds = new Set<string>();
  const byId = new Map<string, VersionSummary>();
  let unavailable = false;
  for (let offset = 0; offset < versions.length; offset += 4) {
    await Promise.all(
      versions.slice(offset, offset + 4).map(async (version) => {
        for (const id of [
          version.id,
          version.legalVersionId,
          snapshotVersionId(version),
        ]) {
          if (id) byId.set(id, version);
        }
        const snapshot = await loadUnits(snapshotVersionId(version))
          .then((units) => scopedSnapshot(units, passage))
          .catch(() => null);
        snapshots.set(version.id, snapshot);
        if (!snapshot) unavailable = true;
        else for (const id of snapshot.keys()) passageIds.add(id);
      }),
    );
  }

  const hasLineage = versions.some(
    (version) =>
      version.legalPredecessorVersionId !== undefined ||
      version.predecessorVersionId !== undefined,
  );
  for (const [position, version] of versions.entries()) {
    const predecessor =
      version.legalPredecessorVersionId ?? version.predecessorVersionId;
    // Older catalogs omitted lineage. Only use chronological order for those catalogs.
    const previous = hasLineage
      ? byId.get(predecessor ?? "")
      : versions[position - 1];
    if (!previous) {
      if (predecessor) unavailable = true;
      continue;
    }
    const before = snapshots.get(previous.id),
      after = snapshots.get(version.id);
    if (!before || !after) continue;
    const recorded = new Set(
      amendments
        .filter(
          (act) =>
            byId.get(act.sourceVersionId ?? "") === previous &&
            byId.get(act.targetVersionId ?? "") === version,
        )
        .flatMap((act) =>
          act.changes.flatMap((change) => [
            change.beforeRef?.logicalId,
            change.afterRef?.logicalId,
          ]),
        ),
    );
    const changes = compareIndexedPassages(before, after, []).filter(
      (change) => !recorded.has(change.id),
    );
    if (changes.length) revisions.set(version.id, { previous, changes });
  }
  // A footnote may stop being cited, or a paragraph may move to another article.
  // Bind mapped amendments to the passage as it existed at the act's endpoints.
  function matchesEndpoint(
    ref: AmendmentUnitRef | null | undefined,
    endpoint?: string | null,
  ) {
    if (!ref?.logicalId) return false;
    const version = byId.get(ref.versionId ?? endpoint ?? "");
    const snapshot = version && snapshots.get(version.id);
    return snapshot ? snapshot.has(ref.logicalId) : true;
  }
  const scopedAmendments = amendments.map((act) => ({
    ...act,
    changes: act.changes.filter(
      (change) =>
        matchesEndpoint(change.beforeRef, act.sourceVersionId) ||
        matchesEndpoint(change.afterRef, act.targetVersionId),
    ),
  }));
  return {
    revisions,
    passageIds,
    scopedAmendments,
    unavailable: unavailable || !passageIds.has(passage),
  };
}
