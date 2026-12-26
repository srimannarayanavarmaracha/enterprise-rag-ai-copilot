# ADR-001: Additive pgvector storage and hybrid retrieval

- **Status:** Implemented in `main` (schema and retrieval path); production-scale acceptance remains open
- **Decision date:** 2026-12-21
- **Implementation reviewed:** 2026-12-26
- **Decision owners:** Project maintainers

## Context

The application originally stored embeddings in the legacy `document_chunks.embedding_csv` field and performed bounded application-side scoring. The domain model and ownership relationship are based on `knowledge_documents` and `document_chunks`; document ownership is represented by `knowledge_documents.uploaded_by`.

The migration needed to preserve those authoritative tables, existing document/chunk data, and tenant ownership. A separate Spring AI vector-store table would duplicate the domain model and complicate ownership enforcement.

## Decision

Keep `knowledge_documents` and `document_chunks` as the authoritative document model. Store versioned pgvector embeddings directly on `document_chunks`, and perform vector candidate retrieval with native PostgreSQL/pgvector SQL.

The legacy `embedding_csv` field is retained for compatibility and migration safety. No destructive removal of legacy data is part of this decision.

## Implemented schema and embedding contract

- Flyway V1 establishes the core application schema.
- Flyway V2 enables the PostgreSQL `vector` extension, creates `embedding_profiles`, and adds nullable `embedding vector(768)` and `embedding_profile_id` fields to `document_chunks`.
- The schema enforces that the embedding and profile identifier are either both null or both present.
- A foreign key ties each chunk embedding to its profile.
- A partial HNSW index uses `vector_cosine_ops`.
- Flyway V3 establishes the single-active-profile constraint and seeds the local profile.
- The current profile is `local / signed-feature-hash / v1`, 768 dimensions, `LOCAL_FEATURE_HASH` task types, and L2 normalization.
- The local implementation uses deterministic signed feature hashing over tokens and character n-grams. It is network-free, but it is not a trained semantic embedding model.

## Retrieval and ownership

- PostgreSQL ranks matching-profile vector candidates using cosine distance.
- User-owned candidates are filtered by `knowledge_documents.uploaded_by = :username` in SQL before ranking and limiting.
- System-owned shared candidates are queried separately under the explicit `uploaded_by = 'system'` policy.
- Candidate counts are bounded per ownership scope.
- The application combines vector similarity (65%) with lexical token overlap (35%) and applies the requested top-K limit.
- Chunks without a pgvector embedding remain eligible as bounded lexical-only candidates when capacity remains.
- The legacy CSV column is not used as the active vector-ranking path.

These predicates are part of retrieval correctness and authorization; vector similarity alone is never an access-control decision.

## Consequences

### Benefits

- Preserves the existing domain model and tenant ownership source of truth.
- Uses native pgvector cosine-distance queries and a corresponding HNSW index.
- Makes embedding dimensions, algorithm revision, task types, and normalization explicit and versioned.
- Keeps migration additive and retains legacy data during transition.
- Avoids requiring an external embedding API for the default local configuration.

### Trade-offs and limitations

- Signed feature hashing is a lexical representation, not a neural semantic embedding model; semantic recall may be limited.
- Existing rows without a pgvector embedding are retrieved through the bounded lexical-only path until separately reprocessed.
- The 65/35 hybrid weighting is a starting configuration, not an empirically optimized ranking model.
- HNSW index performance and recall depend on corpus size, data distribution, and query settings; load/plan evaluation is still required.
- Re-embedding/backfill must be separately designed as bounded, resumable, observable, and non-destructive work.

## Remaining acceptance work

1. Build a representative query/document evaluation set and measure recall@k, ranking quality, and latency.
2. Test cross-owner isolation and shared-system visibility against representative PostgreSQL data.
3. Inspect `EXPLAIN (ANALYZE, BUFFERS)` plans and validate HNSW recall/latency under expected corpus sizes.
4. Define a resumable backfill/re-embedding process for legacy rows, including checkpoints and failure recovery.
5. Rehearse migrations and restore procedures against a staging copy before any production rollout.
6. Keep the legacy column until a separately reviewed retention and rollback decision is approved.

## Rollback and data-retention policy

Do not drop `embedding_csv`, rewrite existing document data, or perform bulk re-embedding as part of routine deployment. Any future backfill, cutover, or legacy-column cleanup requires a separate reviewed plan, verified backup/restore path, and explicit approval. The migrations are additive; this ADR does not authorize destructive database operations.
