import { expect, it, vi } from "vitest";
import type { OrderedEntry } from "../../../lib/api";
import {
  article,
  instrument,
  original,
  nextLaw,
} from "../../../test/reader-fixtures";
import { loadPassageVersions } from "./passage-versions";

const versions = [original, nextLaw];
const source = "logical-1";
const noteId = "note";
function edition(note: string, cited = true) {
  const citation: OrderedEntry = {
    type: "text",
    logicalId: "words",
    text: "See note.",
    references: cited
      ? [
          {
            logicalId: "marker",
            start: 4,
            end: 8,
            target: { type: "footnote", footnoteId: noteId },
          },
        ]
      : [],
  };
  const footnotes: OrderedEntry[] = [
    {
      type: "text",
      logicalId: noteId,
      format: "footnote",
      footnoteLabel: "1",
      text: note,
    },
    {
      type: "text",
      logicalId: "other-note",
      format: "footnote",
      footnoteLabel: "2",
      text: note,
    },
  ];
  return [
    { ...article("article", "1", ""), content: [citation] },
    { ...article("appendix", "2", ""), content: footnotes },
  ];
}
const load = async (id: string) =>
  edition(id === original.currentVersionId ? "Original" : "Revised");
const act = {
  ...instrument,
  changes: [{ ...instrument.changes[0], afterRef: { logicalId: noteId } }],
};

it("finds the cited note across roots and omits unrelated footnotes", async () => {
  const { revisions, unavailable } = await loadPassageVersions(
    versions,
    source,
    [],
    load,
  );
  expect(unavailable).toBe(false);
  expect(
    revisions
      .get(nextLaw.id)
      ?.changes.map(({ id, before, after }) => [id, before?.text, after?.text]),
  ).toEqual([[noteId, "Original", "Revised"]]);
});

it("keeps a mapped amendment once, including a legal version with a corrected snapshot", async () => {
  const result = await loadPassageVersions(versions, source, [act], load);
  expect(result.revisions.size).toBe(0);
  expect(result.scopedAmendments[0].changes).toEqual(act.changes);
});

it("excludes a later amendment to a note after the article has stopped citing it", async () => {
  const third = {
    ...nextLaw,
    id: "later",
    legalVersionId: "later",
    currentVersionId: "later",
    predecessorVersionId: nextLaw.id,
  };
  const laterAct = {
    ...act,
    sourceVersionId: nextLaw.id,
    targetVersionId: third.id,
  };
  const result = await loadPassageVersions(
    [...versions, third],
    source,
    [laterAct],
    async (id) => edition(id, id === original.currentVersionId),
  );
  expect(result.scopedAmendments[0].changes).toEqual([]);
  expect(result.revisions.has(third.id)).toBe(false);
});

it("never bridges a missing snapshot or treats it as an empty edition", async () => {
  const third = {
    ...nextLaw,
    id: "later",
    currentVersionId: "later",
    legalVersionId: "later",
    predecessorVersionId: nextLaw.id,
  };
  const read = vi.fn(async (id: string) => {
    if (id === nextLaw.id) throw new Error("Content unavailable");
    return edition(id);
  });
  const result = await loadPassageVersions(
    [...versions, third],
    source,
    [],
    read,
  );
  expect(result.revisions.size).toBe(0);
  expect(result.unavailable).toBe(true);
  expect(read).toHaveBeenCalledTimes(3);
});

it("marks a broken citation as incomplete and compares branches only to their own predecessor", async () => {
  const broken = await loadPassageVersions(versions, source, [], async () =>
    edition("note").slice(0, 1),
  );
  expect(broken.unavailable).toBe(true);
  expect(broken.revisions.size).toBe(0);
  const branch = {
    ...nextLaw,
    id: "branch",
    currentVersionId: "branch",
    legalVersionId: "branch",
    legalPredecessorVersionId: original.id,
  };
  const result = await loadPassageVersions(
    [...versions, branch],
    source,
    [],
    async (id) => edition(id),
  );
  expect(result.revisions.get(branch.id)?.previous).toBe(original);
});
