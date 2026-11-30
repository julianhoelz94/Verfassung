# 0001 — Platform boundaries

Status: Accepted  
Date: 2026-08-28

## Context

Constitution Atlas is a public site over versioned constitutions. Several services need state. A separate database per stateful service keeps its data ownership and migrations independent. On a single hosting server, nine PostgreSQL processes also carry idle memory overhead.

## Decision

- Each stateful Spring service owns **one** Postgres database. There are no cross-service foreign keys or SQL joins. Coolify hosts the nine databases in one PostgreSQL 16 instance per environment. Each database has its own owner and credentials. Audit uses a separate restricted runtime login. Local and CI stacks retain per-service instances.
- Composition happens in `gateway-web` over HTTP, or later via events. Search and audit are derived, not authorities for article text.
- Local and (later) hosted entry is a **single Caddy reverse proxy**. Browsers talk to `http://localhost` (or the public host), not to individual service ports.
- Schema changes are Flyway forward-only (`V{n}__….sql`). JSONB is allowed for payloads (import staging, draft snapshots, audit, outbox). Editor-service owns `outbox_events` (ADR 0003 / PLAT-6). Other services may add their own outbox later; there is no shared event store.

## Consequences

- Duplicate identifiers (for example catalog `version_id` vs content `version_id`) stay opaque UUIDs.
- Logical backup and restore remain possible per database. The shared production instance couples PostgreSQL upgrades, restarts and instance outages across services. Keep a consistent recovery point for all nine databases and the environment's credentials. Existing installations use the [shared-cluster cutover](../operations/shared-postgres-cutover.md).
- Adding a service means a new Gradle project, its own database and credentials in the deployment configuration, and a Caddy route.
