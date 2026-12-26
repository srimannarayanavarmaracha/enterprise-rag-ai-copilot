# Portfolio Demo: Enterprise RAG & Citation AI Copilot

This guide is a repeatable, interview-friendly walkthrough of the implemented application. It is intended for a local demonstration using an already-configured development environment.

- Repository: https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot
- Frontend (local Compose setup): http://localhost:3001
- Backend API (local Compose setup): http://localhost:8081
- Health endpoint: http://localhost:8081/actuator/health

## 1. Short project pitch

> I built an enterprise-oriented document question-answering application with Java 21 and Spring Boot. Users can upload PDF or text documents, ask questions grounded in their own knowledge base, and inspect citations back to retrieved document chunks. The system combines PostgreSQL pgvector cosine retrieval with lexical relevance, enforces user-scoped document access, and streams chat responses. I focused heavily on authentication, authorization, resource limits, migration safety, and repeatable automated verification.

## 2. What to demonstrate (6–8 minutes)

Use a clean demo account and synthetic, non-confidential content. Do not use real personal, employer, customer, or production documents.

### Before the recording

- Use an already configured local development environment. Do not run database provisioning or migration scripts as part of a live demo.
- Confirm the application is already running and the health endpoint reports healthy.
- Keep AI providers at their default `none` setting. The demo works with the deterministic cited fallback and does not need paid API credentials or external model calls.
- Prepare a small TXT document with the sample content below.
- Use a fresh demo account or a known disposable local test account. Do not expose passwords, JWTs, refresh cookies, database credentials, or secret files on screen.

### Sample document

Save the following as `demo-reliability-notes.txt`:

```text
Title: Example Reliability Engineering Notes

The Acme Orders service accepts customer orders and stores them in PostgreSQL.
Each order has a unique idempotency key so that retrying the same request does not
create a duplicate order.

The inventory service reserves stock before an order is confirmed. Updates use
optimistic locking so concurrent requests cannot silently overwrite one another.

The service publishes order-created events through a transactional outbox.
A background publisher sends pending events to the message broker. Consumers
record processed event identifiers so that redelivery does not repeat business
side effects.

When a message cannot be processed after the configured retry policy, it is
sent to a dead-letter queue for investigation. Operators monitor queue depth,
processing failures, and request latency.

The purpose of these controls is to improve correctness under retries,
concurrency, and temporary downstream failures.
```

This is illustrative synthetic content, not a claim that this separate example platform is integrated with the RAG application.

### Walkthrough

1. **Open the application and authenticate.** Show the user-facing React application and sign in with the demo account.
2. **Ingest a document.** Upload `demo-reliability-notes.txt`. Show that the document appears in the authenticated user's document list.
3. **Ask a grounded question.** Ask: `How does the example order system prevent duplicate orders and handle repeated event delivery?`
4. **Inspect the answer and citations.** Show the answer, cited document title, chunk index, relevance score, and source snippet. Explain that citations point to retrieved chunks; they are how the user can inspect the evidence behind the response.
5. **Show a second retrieval question.** Ask: `What happens when an event cannot be processed after retries?` Confirm that the answer is grounded in the dead-letter queue passage and its citation.
6. **Explain the fallback honestly.** With the default provider configuration, the application uses its deterministic cited fallback. Do not describe this as an LLM-generated answer. The optional Spring AI chat integrations are disabled by default.
7. **Close with the engineering design.** Briefly show the architecture and security sections of the README, then point to the test and production-readiness evidence below.

Do not improvise an administrator demonstration unless a separate, intentionally prepared local admin account and dataset are available. Never elevate a normal demo user or change roles in a live presentation.

## 3. Architecture to explain

```mermaid
flowchart TD
    U[Browser / User] --> FE[React 19 + TypeScript]
    FE --> NG[Nginx]
    NG --> API[Spring Boot API / Java 21]
    API --> SEC[Spring Security + JWT]
    API --> ING[Document ingestion and chunking]
    API --> RET[Hybrid retrieval]
    API --> CHAT[Chat and cited response]
    ING --> DB[(PostgreSQL + pgvector)]
    RET --> DB
    API --> REDIS[(Redis)]
    CHAT --> FALLBACK[Deterministic cited fallback]
    CHAT -. Optional provider, disabled by default .-> LLM[Spring AI chat integration]
```

Key implementation points:

- Existing `knowledge_documents` and `document_chunks` tables remain the authoritative document model.
- New chunk embeddings use a versioned, deterministic local signed feature-hashing profile with 768 dimensions.
- PostgreSQL performs cosine-distance candidate retrieval using pgvector's `<=>` operator and an HNSW cosine index.
- SQL retrieval filters enforce authenticated-user ownership and explicitly shared system-owned document visibility.
- The bounded candidate set is ranked using 65% vector similarity and 35% lexical token overlap.
- Legacy chunks without pgvector embeddings can remain lexical-only candidates; the legacy `embedding_csv` field is retained for migration compatibility.
- Authentication uses short-lived access JWTs and an HttpOnly refresh-token cookie. Refresh tokens are stored as hashes, rotated, and protected by reuse/family-revocation handling.
- Redis supports login-attempt rate limiting. Administrative routes use explicit role-based authorization.
- Resource limits bound document ingestion, uploads, PDF processing, chunking, and chat request sizes/concurrency.

## 4. Explain the embedding trade-off accurately

The current local embedding implementation is deterministic signed feature hashing. It is network-free and avoids external embedding API costs, but it is **not** a trained language model or neural semantic embedding model.

A strong engineering explanation is:

> I chose a deterministic local baseline so the application can run without paid API calls or external embedding credentials. The vector pipeline is versioned and uses pgvector for cosine candidate retrieval, with lexical relevance included in the final ranking. I do not claim neural semantic quality. Before production use, I would benchmark recall@k and ranking quality on representative datasets and compare suitable embedding models under explicit latency, privacy, and cost constraints.

Do not claim that feature hashing understands synonyms or has the semantic quality of a trained embedding model.

## 5. Security and reliability points to highlight

- Public registration creates ordinary `USER` accounts; elevated roles are not self-assigned during registration.
- Authenticated document operations are scoped to the owning user.
- Administrative endpoints enforce `ADMIN` / `SUPER_ADMIN` requirements as documented.
- Refresh tokens are held in an HttpOnly cookie; do not expose cookie values in screenshots or recordings.
- Login-attempt rate limiting uses Redis in the normal application profile.
- Request, upload, PDF, ingestion, and chat limits help bound resource consumption.
- Flyway V1–V3 provide versioned schema evolution; Hibernate uses schema validation rather than automatic schema mutation.
- Existing-database role/baseline transitions are guarded and must not be improvised during a demo.

## 6. Verification evidence

The following checks were completed for the current implementation:

| Check | Result |
|---|---|
| Backend Maven clean verification | 211 tests passed; 0 failures, errors, or skips |
| Targeted Flyway baseline/role transition integration test | 11 tests passed; 0 failures, errors, or skips |
| Frontend TypeScript and Vite production build | Passed |
| CI for the implementation PR | Backend and frontend jobs passed |
| Post-merge CI on `main` | Backend and frontend jobs passed |
| Documentation alignment PR | Merged after review; its PR CI passed |

These are build, test, and CI results. They are not evidence of a production deployment, production database migration, penetration test, or production load test.

## 7. Known limitations and production follow-ups

Be prepared to discuss these openly:

1. Benchmark retrieval quality (including recall@k, ranking relevance, and representative query sets); local feature hashing is a baseline, not neural semantic search.
2. Evaluate embedding backfill and profile-version transitions against representative data.
3. Run query-plan and HNSW tuning, plus realistic concurrent-load and ingestion tests.
4. Validate migrations and deployment in a disposable staging environment before any production database.
5. Establish production TLS ingress, managed secret storage, backup/restore drills, monitoring, alerting, and vulnerability scanning.
6. Review and remediate the outstanding Docker dependency-update workflow failures.

The project is a substantial portfolio implementation, but it is not represented as production-certified.

## 8. Interview questions to prepare for

**Why use PostgreSQL and pgvector instead of a separate vector database?**  
The existing relational document model remains authoritative, and pgvector keeps vector retrieval close to document ownership and metadata. This reduces operational components for this project. A separate vector service could be evaluated if scale, isolation, or retrieval requirements justify it.

**How do you prevent one user from retrieving another user's documents?**  
The authenticated principal is used to scope retrieval in SQL to owned documents and explicitly shared system documents. Access control is enforced server-side rather than relying on frontend filtering.

**Why combine vector and lexical retrieval?**  
Vector similarity can retrieve related feature representations, while lexical overlap can help with exact terms and identifiers. The current implementation combines them with a fixed 65/35 weighting over a bounded candidate set. The weights need evaluation against a representative relevance dataset.

**What happens when an LLM provider is not configured?**  
The default provider is `none`; the application returns its deterministic cited fallback response. The demo should make this behavior explicit rather than implying a model was called.

**What would you improve before production?**  
Retrieval-quality evaluation, realistic load and query-plan tests, staging migration validation, production infrastructure and secret management, backup/restore drills, monitoring, and security scanning.

**What was the most important engineering trade-off?**  
Keeping the existing document ownership model authoritative while adding versioned pgvector embeddings additively, preserving the legacy embedding representation during migration, and keeping the default runtime independent of paid external AI services.

## 9. Suggested recording structure

- 0:00–0:40 — Problem and project pitch.
- 0:40–1:30 — Architecture and technology stack.
- 1:30–4:30 — Sign in, upload a synthetic TXT file, ask two questions, inspect citations.
- 4:30–5:30 — Explain tenant-scoped retrieval, JWT refresh security, and resource controls.
- 5:30–6:30 — Explain the local embedding trade-off and deterministic fallback.
- 6:30–7:00 — Show test evidence and candid production follow-ups.

## 10. Links

- [Source repository](https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot)
- [Architecture and implementation details](../README.md#architecture)
- [Production readiness assessment](./PRODUCTION_READINESS.md)
- [Review and verification report](./REVIEW_AND_VERIFICATION_REPORT.md)
- [Vector storage migration decision](./architecture/ADR-001-vector-storage-migration.md)
