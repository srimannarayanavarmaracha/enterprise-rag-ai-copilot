# Enterprise RAG AI Copilot

An enterprise-oriented Retrieval-Augmented Generation (RAG) application built with Java, Spring Boot, React, PostgreSQL, and Redis.

The application allows authenticated users to ingest documents, retrieve relevant content, and ask questions grounded in their knowledge base. Answers include citations to retrieved document chunks.

## Features

- JWT-based user registration and authentication.
- PDF and TXT document uploads.
- Direct text ingestion through the API.
- Hybrid retrieval combining vector similarity and lexical relevance.
- Grounded answers with document citations and retrieval metadata.
- Server-Sent Events (SSE) chat streaming.
- User-scoped document access and deletion.
- Role-based access control with `USER`, `ADMIN`, and `SUPER_ADMIN`.
- Administrative user and document APIs.
- Redis-backed login-attempt rate limiting.
- Optional chat-model integrations through Spring AI; external AI providers are disabled by default.
- Deterministic fallback behavior when no chat model is available.
- Docker Compose deployment.

## Technology Stack

| Layer | Technologies |
|---|---|
| Backend | Java 21, Spring Boot 4.2.1 |
| Security | Spring Security, JWT, BCrypt |
| AI integration | Spring AI 2.1.1, OpenAI, Google GenAI (optional) |
| Database | PostgreSQL 16, pgvector; versioned 768-dimensional chunk embeddings |
| Rate limiting | Redis 7.4 |
| Frontend | React 19, TypeScript 5.7, Vite 6 |
| Web server | Nginx |
| Build tools | Maven Wrapper, npm |
| Deployment | Docker, Docker Compose |

## Architecture

```mermaid
flowchart TD
    U[User / Browser] --> F[React Frontend]
    F --> N[Nginx]
    N --> B[Spring Boot API]
    B --> S[Spring Security / JWT]
    B --> A[Authentication and Admin Services]
    B --> D[Document Ingestion]
    B --> R[Hybrid Retrieval]
    B --> C[Chat and Answer Synthesis]
    D --> P[(PostgreSQL)]
    R --> P
    B --> P
    B --> Redis[(Redis)]
    C --> AI[Optional OpenAI / Google GenAI]
    C --> FB[Deterministic Fallback]
```

### Request flow

1. A user registers or logs in.
2. The backend returns a JWT.
3. The frontend includes the token in authenticated API requests.
4. The user uploads a PDF/TXT document or submits text.
5. The backend extracts and chunks the content.
6. Document data and chunks are stored in PostgreSQL.
7. A chat request retrieves relevant chunks using hybrid retrieval.
8. The synthesis service generates an answer and returns citations.

## Retrieval and Answer Generation

The retrieval path uses PostgreSQL with the pgvector extension and a versioned embedding profile.

- New chunk embeddings use a deterministic local signed feature-hashing algorithm.
- The active profile is fixed at 768 dimensions and records provider, model, revision, task type, and normalization metadata.
- PostgreSQL performs cosine-distance candidate retrieval using the pgvector `<=>` operator and an HNSW cosine index.
- Retrieval is scoped in SQL to the authenticated user's documents and explicitly shared system-owned documents.
- The application combines vector similarity (65%) and lexical token overlap (35%) to rank the bounded candidate set.
- Legacy chunks without pgvector embeddings remain eligible as lexical-only candidates while capacity remains; the legacy `embedding_csv` column is retained for compatibility and migration safety.

**Embedding limitation:** local signed feature hashing is deterministic and network-free, but it is not a trained language model and does not provide the semantic quality of a modern neural embedding model. Treat it as a zero-cost baseline. Evaluate recall@k and ranking quality on representative documents before making quality or scale claims.

Current document chunking configuration:

- Chunk size: 120.
- Chunk overlap: 25.

The chat API accepts `topK` values from 1 to 10 and defaults to 3. When a chat model is configured, the synthesis service can use it to generate an answer. With the default provider configuration, the application uses its deterministic cited fallback response.

## Security and Access Control

### Authentication

- Registration: `POST /api/v1/auth/register`
- Login: `POST /api/v1/auth/login`
- Passwords are stored using BCrypt hashing.
- Authenticated requests use JWT bearer tokens.
- The frontend keeps the short-lived access token in React memory; the refresh token is held in an HttpOnly cookie and is not readable by frontend JavaScript.

### Roles

| Role | Access |
|---|---|
| `USER` | Authenticated chat and personal document operations |
| `ADMIN` | Administrative user listing |
| `SUPER_ADMIN` | User role management, administrative document operations, and protected monitoring endpoints |

### Security behavior

- Registration and login are public.
- Actuator health and info endpoints are public.
- Chat and personal document endpoints require authentication.
- Administrative endpoints enforce role-based authorization.
- Metrics and Prometheus endpoints require `SUPER_ADMIN`.
- Unauthorized requests return HTTP 401.
- Authenticated users without the required role receive HTTP 403.
- Login attempts are rate-limited by client IP.
- Forwarded client IP information is trusted only when the immediate caller matches the configured trusted proxy.
- Error-dispatch handling preserves the intended authorization response status.

The normal application profile uses Redis for login-attempt tracking. The test profile uses an in-memory implementation.

Repeated failed login attempts can result in HTTP 429 with a `Retry-After` header. If the rate-limiting service is unavailable, the application can return HTTP 503 without exposing internal Redis details.

## API Reference

Base backend URL in the Docker Compose setup:

`http://localhost:8081`

Authenticated requests must include:

```http
Authorization: Bearer YOUR_JWT_TOKEN
```

### Authentication

#### Register

`POST /api/v1/auth/register`

Request:

```json
{
  "email": "user@example.com",
  "password": "YourStrongPassword123",
  "fullName": "Example User"
}
```

Validation:

- Email must be valid and no longer than 150 characters.
- Password must contain 12–72 characters and must not exceed 72 UTF-8 bytes.
- Full name is required and has a maximum length of 100 characters.

Successful registration returns HTTP 201.

#### Login

`POST /api/v1/auth/login`

Request:

```json
{
  "email": "user@example.com",
  "password": "YourStrongPassword123"
}
```

Successful authentication returns:

```json
{
  "token": "JWT_TOKEN",
  "email": "user@example.com",
  "fullName": "Example User"
}
```

### Chat

#### Ask a question

`POST /api/v1/chat/ask`

Requires authentication.

Request:

```json
{
  "question": "Explain the main concepts in my uploaded documents.",
  "topK": 3
}
```

`topK` is optional, defaults to 3, and accepts values from 1 to 10.

The response contains:

- `answer`
- `provider`
- `retrievalLatencyMs`
- `topMatchScore`
- `citations`

Each citation contains a document identifier, document title, chunk index, relevance score, and snippet.

#### Stream an answer

`GET /api/v1/chat/stream`

Requires authentication.

Query parameters:

- `question` — required.
- `topK` — optional; defaults to 3 and accepts values from 1 to 10.

The endpoint produces Server-Sent Events using `text/event-stream`.

### Documents

All document endpoints below require authentication.

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/documents` | List the authenticated user's documents |
| POST | `/api/v1/documents/text` | Ingest text content |
| POST | `/api/v1/documents/upload` | Upload a PDF or TXT file |
| DELETE | `/api/v1/documents/{id}` | Delete an owned document |

#### Submit text

`POST /api/v1/documents/text`

Request:

```json
{
  "title": "Architecture Notes",
  "content": "The system uses a layered architecture..."
}
```

Successful ingestion returns HTTP 201.

#### Upload a file

`POST /api/v1/documents/upload`

Use multipart form data with the field name `file`.

Example:

```bash
curl -X POST http://localhost:8081/api/v1/documents/upload \
  -H "Authorization: Bearer YOUR_JWT_TOKEN" \
  -F "file=@architecture-notes.pdf"
```

The current ingestion implementation supports PDF and TXT files. PDF signatures are validated and filenames are checked against path traversal.

### Administration

Administrative routes are protected by role-based authorization.

| Method | Endpoint | Required role |
|---|---|---|
| GET | `/api/v1/admin/users` | `ADMIN` or `SUPER_ADMIN` |
| PATCH | `/api/v1/admin/users/{id}/role` | `SUPER_ADMIN` |
| GET | `/api/v1/admin/documents` | `SUPER_ADMIN` |
| GET | `/api/v1/admin/documents/{id}` | `SUPER_ADMIN` |
| DELETE | `/api/v1/admin/documents/{id}` | `SUPER_ADMIN` |

#### Update a user's role

`PATCH /api/v1/admin/users/{id}/role`

Request:

```json
{
  "role": "ADMIN"
}
```

Supported role identifiers are `USER`, `ADMIN`, and `SUPER_ADMIN`. The service applies additional restrictions to role changes, including protections against self-role changes and modifications to existing super-administrator accounts.

### Monitoring

| Endpoint | Access |
|---|---|
| `/actuator/health` | Public |
| `/actuator/info` | Public |
| `/actuator/metrics` | `SUPER_ADMIN` |
| `/actuator/prometheus` | `SUPER_ADMIN` |

## Continuous Integration

GitHub Actions validates changes through three jobs:

- **Backend:** Java 21, PostgreSQL pgvector test image, and Maven `verify` (including the backend test suite).
- **Frontend:** Node.js, `npm ci`, TypeScript checks, and the Vite production build.
- **Windows wrapper:** verifies Maven Wrapper bootstrap and distribution checksum on Windows.

The workflow runs on pushes to branches and pull requests targeting `main`. The latest verified run for the documentation baseline commit `393d713` passed all three jobs: [GitHub Actions run](https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot/actions/runs/52286444119).

A green CI run confirms the checks configured in this repository; it does not certify an internet-facing production deployment.

## Local Development Setup

### Prerequisites

Install:

- Java 21 JDK.
- Node.js 20 or compatible version.
- npm.
- Docker Desktop with Docker Compose.
- Git.

### 1. Clone the repository

```powershell
git clone https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot.git

Set-Location .\enterprise-rag-ai-copilot
```

### 2. Configure environment variables

Create a local environment file:

```powershell
Copy-Item .env.example .env
```

Generate the Redis ACL and password files required by Compose:

```powershell
.\scripts\setup-local-secrets.ps1
```

On Linux or macOS, run:

```bash
./scripts/setup-local-secrets.sh
```

The scripts create the Redis ACL/password files, `secrets/db_runtime_password.txt`, `secrets/db_migrator_password.txt`, and a disabled Gemini placeholder when missing. Generated secret values are not displayed. Existing PostgreSQL password files are preserved unless explicitly instructed to rotate them. These files provide credentials; they do not create PostgreSQL roles or grant database privileges.

Edit `.env` locally and configure strong values for:

- `DB_PASSWORD`
- `JWT_SECRET`
- Hibernate schema management uses `validate` by default (`JPA_DDL_AUTO=validate`). Flyway owns schema creation and evolution; Hibernate does not automatically update the schema. The opt-in `production` profile also enforces validation, secure refresh cookies, explicit CORS origins, and non-disclosing error responses.

For local development, keep `REFRESH_COOKIE_SECURE=false` and `AUTH_ALLOWED_ORIGINS=http://localhost:3001`. For an HTTPS deployment, use a secure cookie and set the exact trusted frontend origin(s).

The supplied AI provider defaults are `none`. This allows the application to use its fallback behavior without requiring external AI credentials.

Optional API keys:

- `OPENAI_API_KEY`
- `GEMINI_API_KEY`

Provider selection is controlled through:

- `AI_CHAT_PROVIDER`
- `AI_EMBEDDING_PROVIDER`

The exact provider configuration should be kept consistent with the Spring AI dependencies and application configuration.

**Security:** Never commit `.env` or expose its contents in public issues. Use `.env.example` as the placeholder configuration template.

### 3. Configure the PostgreSQL volume

The Compose configuration uses an external Docker volume.

Its name is configured through:

`POSTGRES_VOLUME_NAME`

If it is not specified, the default name is:

`enterprise-rag-ai-copilot_postgres_data`

For a brand-new installation only, create the default volume:

```powershell
docker volume create enterprise-rag-ai-copilot_postgres_data
```

If an existing PostgreSQL volume is already in use, preserve it. Set `POSTGRES_VOLUME_NAME` in `.env` to the exact existing volume name.

The volume contains persistent database data. Do not remove it when rebuilding containers.

### 4. Provision PostgreSQL roles for a fresh installation

This procedure is only for a brand-new application database. Do not use it against an existing application database.

1. Start PostgreSQL after creating the external volume:

   ```powershell
   docker compose up -d postgres
   docker compose ps postgres
   ```

2. Install the pgvector extension in the application database as a PostgreSQL administrator. The Compose image includes pgvector, but the extension must be created in each database before role provisioning:

   ```powershell
   psql -h 127.0.0.1 -p 5433 -U postgres -d ragcopilot -v ON_ERROR_STOP=1 -c "CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;"
   if ($LASTEXITCODE -ne 0) { throw "pgvector extension installation failed." }
   ```

3. From the repository root, provision the restricted database roles as a PostgreSQL administrator:

   ```powershell
   $ErrorActionPreference = "Stop"
   $env:RAG_TARGET_DATABASE = "ragcopilot"
   $env:RAG_RUNTIME_PASSWORD = [System.IO.File]::ReadAllText((Join-Path $PWD "secrets/db_runtime_password.txt")).Trim()
   $env:RAG_MIGRATOR_PASSWORD = [System.IO.File]::ReadAllText((Join-Path $PWD "secrets/db_migrator_password.txt")).Trim()

   try {
       psql -h 127.0.0.1 -p 5433 -U postgres -d ragcopilot -v ON_ERROR_STOP=1 -f .\scripts\provision-fresh-database-roles.sql
       if ($LASTEXITCODE -ne 0) { throw "Database role provisioning failed." }
   }
   finally {
       Remove-Item Env:RAG_TARGET_DATABASE -ErrorAction SilentlyContinue
       Remove-Item Env:RAG_RUNTIME_PASSWORD -ErrorAction SilentlyContinue
       Remove-Item Env:RAG_MIGRATOR_PASSWORD -ErrorAction SilentlyContinue
   }
   ```

   Authenticate using the PostgreSQL administrator password. For a new Compose volume, this is initially supplied by `DB_PASSWORD`. Changing `DB_PASSWORD` does not change the password of an already initialized PostgreSQL volume.

4. The provisioning script creates the `rag_runtime` and `rag_migrator` roles and their database/schema privileges. It does not create application tables or run Flyway migrations. The backend subsequently runs Flyway V1–V3 using `rag_migrator`; application queries use `rag_runtime`.

**Important:** The script revokes `CREATE` on the `public` schema and `TEMPORARY` on the database from `PUBLIC`. Other database users that require these privileges need explicit administrator grants.

### Existing database: guarded V1 baseline transition

Do not use the fresh-install provisioning script against an existing database. The separate `scripts/provision-database-roles.sql` script is only for the verified legacy state with the complete V1 schema and a Flyway V1 baseline record. It rejects incompatible states, including an existing V2 schema. Back up and verify the database before considering this transition. If the schema or migration history differs, stop and review it.

### 5. Validate and start the application

From the repository root:

```powershell
docker compose config --quiet
docker compose up -d --build
```

Check service status:

```powershell
docker compose ps
```

View backend logs:

```powershell
docker compose logs -f backend
```

### 6. Open the application

| Component | Address |
|---|---|
| Frontend | http://localhost:3001 |
| Backend API | http://localhost:8081 |
| Backend health | http://localhost:8081/actuator/health |

The frontend, backend, and PostgreSQL host ports are bound to loopback by default. Redis is not published to the host. This Compose file is intended for local development and controlled demonstrations, not as a complete internet-facing production deployment.

### Production profile (pre-deployment gate)

The backend includes an opt-in `production` Spring profile. To activate it, set `SPRING_PROFILES_ACTIVE=production` in `.env` and configure a strong `DB_PASSWORD`, `JWT_SECRET`, HTTPS cookie settings, and exact `AUTH_ALLOWED_ORIGINS`. The profile fails closed on missing database credentials, forces `spring.jpa.hibernate.ddl-auto=validate`, enables secure refresh cookies, and suppresses detailed server errors.

**Database migration:** Flyway V1, V2, and V3 provide the versioned schema migrations. V1 creates the core application tables. V2 adds the embedding profile and pgvector-backed document chunk fields while retaining the legacy `embedding_csv` field. V3 establishes and seeds the active embedding profile. Compose runs Flyway with `rag_migrator`, while application queries use `rag_runtime`. Fresh installations and the guarded V1-baseline transition for eligible existing databases have separate administrator-run role provisioning scripts; see the procedures above. Do not baseline an unknown schema or run the fresh-install script against an existing database. The production profile remains a pre-deployment safeguard, not production certification. See [`docs/PRODUCTION_READINESS.md`](docs/PRODUCTION_READINESS.md).

Register a user through the frontend and sign in to begin uploading documents and asking questions.

## Running Tests and Builds

### Backend verification

From the repository root:

```powershell
Set-Location .\backend

.\mvnw.cmd clean verify

Set-Location ..
```

The test profile uses its own configuration and an in-memory login-attempt implementation.

### Frontend production build

From the repository root:

```powershell
Set-Location .\frontend

npm ci
npm run build

Set-Location ..
```

### Docker Compose validation

```powershell
docker compose config --quiet
```

## Project Structure

```text
enterprise-rag-ai-copilot/
│
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/
│   │   │   │   └── com/srimannarayana/rag/
│   │   │   │       ├── security/
│   │   │   │       ├── web/
│   │   │   │       ├── rag/
│   │   │   │       └── ...
│   │   │   └── resources/
│   │   └── test/
│   ├── Dockerfile
│   └── mvnw.cmd
│
├── frontend/
│   ├── src/
│   ├── Dockerfile
│   └── package.json
│
├── .env.example
├── .gitignore
├── docker-compose.yml
└── README.md
```

## Configuration Reference

| Variable | Purpose |
|---|---|
| `DB_URL` | Database connection URL |
| `DB_DRIVER` | Database driver |
| `DB_USER` | Database username |
| `DB_PASSWORD` | Database password |
| `POSTGRES_VOLUME_NAME` | External PostgreSQL volume name |
| `JWT_SECRET` | JWT signing secret |
| `AI_CHAT_PROVIDER` | Chat model provider selection |
| `AI_EMBEDDING_PROVIDER` | Embedding provider selection |
| `OPENAI_API_KEY` | Optional OpenAI API key |
| `GEMINI_API_KEY` | Optional Google Gemini API key |
| `SERVER_PORT` | Backend server port |
| `SPRING_PROFILES_ACTIVE` | Optional Spring profile; use `production` only after the database schema is provisioned and validated |

Use `.env.example` as the source of truth for the complete environment template and default values.

## Important Notes

- Document listing, retrieval, and deletion are scoped to the authenticated user.
- Supported document ingestion formats are PDF and TXT, plus direct text ingestion through the API.
- PostgreSQL data persists in the external Docker volume.
- AI credentials are optional when using the default fallback configuration.
- Do not expose JWT secrets, database credentials, or API keys.
- Do not remove the PostgreSQL volume when rebuilding or updating the application.

## License

This project is licensed under the MIT License. See [LICENSE](LICENSE) for details.

## Production origin and cookie safeguards

When `SPRING_PROFILES_ACTIVE=production` is enabled, startup requires explicitly configured HTTPS browser origins. Localhost, plain-HTTP, path-bearing, and malformed origins are rejected. The production profile forces `Secure` refresh cookies.
