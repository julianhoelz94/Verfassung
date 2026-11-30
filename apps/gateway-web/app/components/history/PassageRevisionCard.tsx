import type { VersionSummary } from "../../../lib/api";
import type { PassageRevision } from "../../../lib/constitution-history";
import { snapshotVersionId } from "../../../lib/reading";
import styles from "./ConstitutionHistory.module.css";

export function PassageRevisionCard({
  revision,
  version,
  owner,
  returnTo,
  t,
}: {
  revision: PassageRevision;
  version: VersionSummary;
  owner: string;
  returnTo: string;
  t: (en: string, de: string) => string;
}) {
  const { previous, changes } = revision;
  return (
    <article className={styles.event}>
      <h3>
        {previous.versionLabel} → {version.versionLabel}
      </h3>
      {changes.map(({ id, label, before, after }) => {
        const entry = after?.entry ?? before?.entry;
        const title =
          entry?.format === "footnote"
            ? [t("Footnote", "Fußnote"), entry.footnoteLabel]
                .filter(Boolean)
                .join(" ")
            : entry?.table?.caption ||
              (before?.text === after?.text && entry?.references?.length
                ? entry.text
                : null) ||
              label;
        const query = new URLSearchParams({
          from: snapshotVersionId(previous),
          to: snapshotVersionId(version),
          passage: id,
          return: returnTo,
        });
        return (
          <section key={id} className={styles.change}>
            <h4>
              <a href={owner + "/compare?" + query}>{title}</a>
            </h4>
            {before?.text !== after?.text ? (
              <dl className={styles.revisionText}>
                <dt>{previous.versionLabel}</dt>
                <dd>{before?.text ?? t("Not present", "Nicht vorhanden")}</dd>
                <dt>{version.versionLabel}</dt>
                <dd>{after?.text ?? t("Not present", "Nicht vorhanden")}</dd>
              </dl>
            ) : null}
          </section>
        );
      })}
    </article>
  );
}
