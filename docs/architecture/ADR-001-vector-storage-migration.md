# ADR-001: Safe migration from CSV embeddings to pgvector

- **Status:** Proposed; implementation intentionally deferred
- **Date:** 2026-12-21
- **Decision owners:** Project maintainers

## Context

The current `document_chunks.embedding_csv` column stores vectors as comma-separated text. Retrieval loads a bounded candidate set (up to 100 user-owned chunks and up to 100 system-owned chunks), then calculates cosine and lexical scores in the application. This avoids an unbounded corpus scan, but it is not database-native approximate-nearest-neighbour (ANN) retrieval and does not provide a reliable scale path.

The application can use different embedding providers and a deterministic 64-dimensional local fallback. Existing rows therefore may contain vectors with different dimensions or semantics. A pgvector column with one fixed dimension cannot safely be introduced until the active embedding model, dimensions, and historical data are inventoried.

## Decision

Do not replace or reinterpret `embedding_csv` in-place. Do not let Hibernate `ddl-auto=update` perform this migration. Introduce native vector retrieval only through a versioned, rehearsed migration with a compatibility window.

## Required rollout

1. **Inventory and freeze the embedding contract**
   - Record provider, model identifier, model version, dimensions, normalization policy, and preprocessing version for every newly generated embedding.
   - Identify legacy rows with missing, malformed, non-finite, or inconsistent-dimension vectors.
   - Choose the target production embedding model and fixed dimension. The local 64-dimensional fallback must not be silently mixed with provider embeddings.
2. **Establish a migration baseline**
   - Export the exact schema from a representative existing database and verify it against the entity mappings.
   - Create a Flyway baseline for existing installations and a clean-install migration chain.
   - Test the migration on a restored copy of the real database, not on the only copy of user data.
3. **Additive schema change**
   - Enable the PostgreSQL `vector` extension through an explicit migration and a deployment role that has the required privilege.
   - Add nullable vector and embedding metadata columns while retaining `embedding_csv`.
   - Add tenant/owner and document visibility constraints to every vector query. Never rely on vector similarity alone for authorization.
4. **Backfill and validate**
   - Backfill in bounded batches with resumable checkpoints and rate limits.
   - Re-embed rows whose dimensions/model metadata do not match the target contract; do not parse and cast incompatible vectors.
   - Compare row counts, ownership, null rates, dimensions, and sampled retrieval results before cutover.
5. **Dual-read / shadow evaluation**
   - Keep the current bounded retrieval as the fallback while shadow-running pgvector retrieval.
   - Measure recall@k, ranking quality, latency, database CPU, and query plans on representative tenant sizes.
   - Validate that private chunks are never returned across owners and system-owned chunks remain globally visible by explicit policy.
6. **Cutover and rollback**
   - Enable pgvector retrieval behind a feature flag only after parity and load criteria pass.
   - Keep the legacy column through at least one verified release and backup/restore cycle.
   - Roll back by switching the feature flag to legacy retrieval; do not drop legacy data in the cutover migration.
7. **Cleanup**
   - Remove CSV storage only in a later migration after successful production operation, verified backups, and an explicit retention decision.

## Index and query considerations

- Select HNSW or IVFFlat only after measuring dataset size, write rate, memory budget, and recall/latency trade-offs.
- Use the matching distance operator and operator class for the selected metric; ensure query ordering can use the index.
- Apply owner/system visibility predicates in SQL before results are exposed to the application. Verify plans with `EXPLAIN (ANALYZE, BUFFERS)` using realistic data.
- Bound result count and query work; retain request timeouts and database statement timeouts.
- Revisit index maintenance and vacuum behavior as documents are ingested and deleted.

## Acceptance criteria

- Clean database and existing-database upgrade both pass automated migration tests.
- A restored production-like database passes migration and rollback/restore rehearsal.
- Every row has a validated model/version/dimension contract or is explicitly marked for re-embedding.
- Automated cross-owner retrieval tests pass for both vector and lexical/hybrid paths.
- Retrieval-quality and load tests meet documented SLOs at expected tenant and corpus sizes.
- Backups, monitoring, migration runbooks, and feature-flag rollback are operationally tested.

## Consequences

This defers pgvector implementation until schema and embedding compatibility are known. It avoids risking existing documents and avoids presenting an unverified database migration as production-safe. The current bounded CSV retrieval remains a constrained baseline, not a scale-ready vector architecture.
