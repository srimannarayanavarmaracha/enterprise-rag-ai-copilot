# Production Readiness Assessment

**Assessment:** hardened local/demo baseline; **not approved for an internet-facing production release**.

This assessment describes the implementation merged into `main` at commit `73861b9` and verification evidence available on 2026-12-26. It does not certify a live production deployment or independently validate production infrastructure, secrets, database state, or operational controls.

## Implemented capabilities

- Java 21 / Spring Boot backend and React 19 / TypeScript frontend.
- JWT access authentication, short-lived access tokens, HttpOnly refresh cookies, hashed refresh-token storage, rotation, and reuse/family-revocation handling.
- Role-based authorization for `USER`, `ADMIN`, and `SUPER_ADMIN`.
- Refresh-request Origin and custom-header checks; production-only HTTPS origin validation and secure-cookie enforcement.
- PostgreSQL schema evolution through Flyway V1–V3, with Hibernate schema validation rather than automatic schema updates.
- pgvector-backed 768-dimensional embeddings stored on the existing `document_chunks` domain table, associated with a versioned embedding profile.
- SQL-level owner/system visibility filtering before vector candidate ranking; bounded candidate retrieval and hybrid vector/lexical ranking.
- Deterministic, zero-network local signed feature hashing. This is a lexical feature representation, not a trained semantic embedding model.
- Bounded chat, raw-text, multipart, ingestion, PDF extraction, chunking, and embedding-input resource handling.
- Redis-backed runtime token revocation and login-attempt controls; Redis is not published to the host in the supplied Compose configuration.
- Loopback-bound local Compose host ports, external persistent PostgreSQL volume, and local secret bootstrap scripts.
- CI for backend Maven verification and frontend production build on branch pushes and pull requests to `main`.

## Verification evidence

| Check | Result / evidence |
|---|---|
| Backend Maven verification | PASS: 211 tests, 0 failures, 0 errors, 0 skipped in the reported local verification |
| Targeted Flyway baseline/role-transition regression | PASS: 11 tests, 0 failures, 0 errors, 0 skipped |
| Frontend production build | PASS: TypeScript build and Vite production build |
| GitHub Actions on merged `main` | PASS: backend-test and frontend-build on commit `73861b9` |
| PR-specific CI before merge | PASS: backend-test and frontend-build |
| Production deployment | NOT VERIFIED |
| Live production database migration | NOT RUN as part of this review |
| Internet-facing security/load testing | NOT VERIFIED |

These results are evidence for the tested source revision and reported local environment. They are not a substitute for production-like deployment testing.

## Release blockers and follow-up work

1. **Operational infrastructure:** provide TLS ingress, managed secret storage, environment isolation, monitoring and alerting, log retention/redaction, and a documented incident process.
2. **Backup and recovery:** automate encrypted backups, off-site retention, recovery-point/recovery-time objectives (RPO/RTO), and recurring restore drills. A prior manual isolated restore exercise is not equivalent to an operational recovery program.
3. **Embedding quality:** the current local feature-hashing representation is deterministic but not neural/semantic. Build a representative evaluation set and measure recall@k, ranking quality, and latency before choosing any future embedding model. Keep external paid APIs disabled unless explicitly approved.
4. **Legacy embedding coverage:** legacy rows without a matching pgvector embedding are handled through bounded lexical-only candidate retrieval. Plan any re-embedding/backfill as a separately reviewed, resumable, non-destructive operation.
5. **Performance and scale:** run representative tenant/corpus load tests, inspect PostgreSQL query plans, and validate HNSW recall/latency and index maintenance behavior.
6. **Supply-chain assurance:** pin GitHub Actions to verified immutable commit SHAs; add dependency and container vulnerability scanning with a remediation policy. Dependabot Docker update jobs have produced failed runs and need investigation.
7. **Production runtime verification:** verify production-profile startup, TLS/proxy behavior, Redis availability/failure behavior, and Flyway execution against a safely provisioned staging database before release.
8. **Repository governance:** consider requiring pull requests and successful CI checks on `main` through branch protection/rulesets.

## Release decision

The project is suitable to present as a substantial engineering portfolio project and to run as a controlled local demonstration. Do **not** describe it as production-certified or deploy it publicly until the release blockers above are addressed and verified. The `production` Spring profile is a fail-closed configuration safeguard, not production certification.

See [ADR-001](architecture/ADR-001-vector-storage-migration.md) for the implemented vector-storage decision and remaining evaluation considerations.
