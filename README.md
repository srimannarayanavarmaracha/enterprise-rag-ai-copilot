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
- Optional OpenAI and Google Gemini integrations through Spring AI.
- Deterministic fallback behavior when no chat model is available.
- Docker Compose deployment.

## Technology Stack

| Layer | Technologies |
|---|---|
| Backend | Java 21, Spring Boot 4.2.0 |
| Security | Spring Security, JWT, BCrypt |
| AI integration | Spring AI, OpenAI, Google GenAI |
| Database | PostgreSQL 16, pgvector-compatible configuration |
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

The retrieval implementation combines two relevance signals:

- Vector similarity: 65%.
- Lexical relevance: 35%.

The configured local embedding dimension is 64. When an embedding model is available, the retrieval service can use it; otherwise, it has a feature-hashing fallback.

Retrieval combines cosine similarity and lexical overlap and respects document visibility for the authenticated user.

Current document chunking configuration:

- Chunk size: 120.
- Chunk overlap: 25.

The chat API accepts `topK` values from 1 to 10 and defaults to 3.

When a chat model is available, the synthesis service can use it to generate an answer. Otherwise, it provides a deterministic cited fallback response.

## Security and Access Control

### Authentication

- Registration: `POST /api/v1/auth/register`
- Login: `POST /api/v1/auth/login`
- Passwords are stored using BCrypt hashing.
- Authenticated requests use JWT bearer tokens.
- The frontend stores the token using the `rag_jwt` local-storage key.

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

Edit `.env` locally and configure strong values for:

- `DB_PASSWORD`
- `JWT_SECRET`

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

### 4. Validate and start the application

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

### 5. Open the application

| Component | Address |
|---|---|
| Frontend | http://localhost:3001 |
| Backend API | http://localhost:8081 |
| Backend health | http://localhost:8081/actuator/health |

The backend host port is bound to loopback (`127.0.0.1`). The frontend and PostgreSQL ports are published without an explicit loopback-only binding. Apply appropriate firewall and network restrictions before exposing the application to an untrusted network.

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
