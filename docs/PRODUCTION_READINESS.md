# Production Readiness Assessment

**Assessment:** improved local/demo baseline; **not approved for an internet-facing production release**.

This assessment reflects the current working copy and local verification results reported by the project owner. It does not certify a production deployment or replace independent review of the live infrastructure, secrets, database, and deployment environment.

## Implemented in this working copy

- Configurable exact-origin CORS and a test covering origin parsing and empty configuration rejection.
- Refresh-cookie requests validate both the `Origin` and the required custom CSRF header.
- Refresh tokens are stored as hashes and rotated server-side; access tokens are held in React memory rather than browser storage.
- Resource limits cover chat, raw-text requests, multipart requests, ingestion concurrency, PDF parsing, extracted text, chunks, and per-chunk embedding input.
- Compose host ports bind to loopback by default; Redis is not published to the host; PostgreSQL uses an external persistent volume.
- Local Redis secret bootstrap scripts exist for PowerShell and POSIX shell.
- CI runs backend Maven verification and frontend production build.
- CSV embedding serialization rejects non-finite values and vectors above a defensive dimension ceiling; malformed legacy vectors are treated as unavailable, and retrieval tie-breaking is deterministic.
- An opt-in Spring `production` profile now forces Hibernate schema validation, secure refresh cookies, explicit allowed origins, and non-disclosing error responses.

- Flyway V1 is included and tested against a clean PostgreSQL database. Docker Compose enables Flyway with Hibernate schema validation.
## Release blockers

1. **Existing database baseline and migration safety:** the existing database has a successful Flyway V1 baseline. Read-only comparison confirmed that the inspected columns, data types, lengths, identity properties, constraints, and indexes across all four application tables align with V1. This is structural compatibility evidence, not an independent schema-diff review. A manual PostgreSQL backup and isolated restore drill passed on 2026-12-23: the backup restored successfully into a separate PostgreSQL 16.16 instance, all five table row counts matched the source database, and the restored database contained 5 base tables, 12 indexes, and 41 constraints. This does not establish automated recovery or production disaster-recovery readiness.
2. **Retrieval scale:** embeddings are stored as CSV text and similarity scoring is performed in application memory over bounded candidates. The pgvector dependency is present, but this path is not database-native ANN retrieval. Follow [ADR-001](architecture/ADR-001-vector-storage-migration.md) to establish embedding dimensions/model versioning, a safe baseline, additive backfill, pgvector indexes, tenant/user filtering, and retrieval-quality/load tests before scale claims.
3. **Infrastructure and operations:** provide TLS ingress, managed secret storage, scheduled backup automation, retention and off-site storage, backup encryption, documented recovery-point and recovery-time objectives (RPO/RTO), recurring restore drills, monitoring and alerting, capacity/resource limits, rate limiting at the edge, log retention/redaction, disaster recovery, and a documented incident process.
4. **Supply-chain assurance:** pin GitHub Actions to verified immutable commit SHAs; add dependency/container scanning and a vulnerability remediation policy.
5. **Runtime verification:** reproduce the locally passing backend test suite, frontend production build, Docker builds, Compose validation, and end-to-end checks in CI. Complete production-profile startup and deployment verification against a safely migrated database before release.
6. **Deployment topology:** the supplied Compose file is for local development/demonstrations, not internet-facing production. Deploy behind a correctly configured TLS reverse proxy and verify trusted proxy/client-IP handling.

## Verification status in this workspace

| Check | Result |
|---|---|
| Original ZIP integrity and safe extraction | PASS |
| Java 21 available | PASS |
| Backend Maven verification | PASS: 155 tests reported passing in the current local checkout |
| Frontend dependency installation/build | PASS: npm ci and production build completed; 69 packages installed and zero vulnerabilities reported |
| Docker/Compose configuration and runtime | PASS: Compose configuration validated and backend container running; full production deployment validation remains outstanding |
| YAML/JSON/XML static parsing | PASS (release-candidate validation) |
| Clean-database Flyway migration and existing-database baseline | PASS: V1 succeeded against a separate clean PostgreSQL database; existing database has a successful version 1 BASELINE record and inspected schema structures align with V1. Manual backup/restore drill PASS (2026-12-23); automated backup policy and production deployment verification remain outstanding |

The current local checkout has subsequently reported 155 backend tests passing. This is local verification evidence, not an independently reproduced CI result.

## Release decision

Use the revised archive for review and local validation. Do not describe the system as production-ready or deploy it publicly until all release blockers above are closed and verified. The `production` profile is a fail-closed configuration gate, not a substitute for schema migrations or operational readiness.


## Production origin and cookie safeguards (release-candidate update)

- Compose no longer injects `REFRESH_COOKIE_SECURE=false`, which previously overrode the production profile and could disable the Secure attribute on refresh cookies.
- Compose now requires `AUTH_ALLOWED_ORIGINS` instead of silently falling back to localhost. The example `.env` value is intentionally local-only; replace it with real HTTPS origins before activating the production profile.
- `ProductionOriginGuard` rejects empty, non-HTTPS, localhost, path-bearing, query-bearing, fragment-bearing, and user-info-bearing origins when the `production` profile is active.
- Surefire reports confirm that ProductionOriginGuardTest ran locally: 3 tests, 0 failures, 0 errors, and 0 skipped. CI reproduction remains part of release verification.
