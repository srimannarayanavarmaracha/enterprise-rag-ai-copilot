# Enterprise RAG & Citation AI Copilot

[![CI](https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot/actions/workflows/ci.yml/badge.svg)](https://github.com/srimannarayanavarmaracha/enterprise-rag-ai-copilot/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Spring AI](https://img.shields.io/badge/Spring_AI-2.1-6DB33F?style=flat-square&logo=spring&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-pgvector-316192?style=flat-square&logo=postgresql&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

An enterprise Retrieval-Augmented Generation (RAG) knowledge platform built with **Java 21, Spring Boot 4.2, Spring AI 2.1, Spring Security (Stateless JWT), PostgreSQL (`pgvector`), and React + TypeScript**.

## Architecture

```mermaid
flowchart LR
    UI[React Copilot UI] -->|JWT + SSE| SEC[Spring Security JWT Filter]
    SEC --> DOC[DocumentIngestionService]
    SEC --> CHAT[ChatController /ask & /stream]
    DOC -->|PDF / MD / TXT| CHUNK[TextChunker + Embeddings]
    CHUNK --> DB[(PostgreSQL + pgvector)]
    CHAT --> RET[HybridRetrievalService: Vector + Lexical]
    RET --> DB
    RET --> LLM[LlmSynthesisService / Spring AI ChatClient]
    LLM -->|Grounded Answer + Citations| UI
```

## Key Engineering Highlights

- **Hybrid Retrieval (`0.65` Dense Vector + `0.35` Lexical Overlap):** Combines cosine similarity over embeddings with exact keyword matching so technical identifiers, error codes, and conceptual queries both rank accurately.
- **Pluggable Spring AI Provider + Graceful Offline Mode:** Supports **OpenAI** or **Google GenAI (Gemini)** via `AI_CHAT_PROVIDER` / `OPENAI_API_KEY` / `GEMINI_API_KEY`, and degrades cleanly to deterministic grounded citation synthesis for local/CI runs without external API keys.
- **SSE Token Streaming (`/api/v1/chat/stream`):** Uses Java 21 virtual threads to stream citations, answer tokens, and retrieval latency metrics over Server-Sent Events.
- **Stateless JWT Security:** BCrypt password hashing + HMAC-SHA256 JWT authentication protecting ingestion and query endpoints.

## Quick Start (Docker Compose)

```bash
cp .env.example .env
# Optional: set AI_CHAT_PROVIDER=openai (or google-genai) and your API key in .env
docker compose up --build
```
- **React Copilot UI:** `http://localhost:3001` - Register a new account to get started.
- **Backend Health:** `http://localhost:8081/actuator/health`

## API Quick Check

```bash
# 1. Register a new account
curl -s -X POST http://localhost:8081/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"architect@srimannarayana.dev","password":"ChangeThis@123","fullName":"Lead Architect"}'

# 2. Authenticate and capture JWT
TOKEN=$(curl -s -X POST http://localhost:8081/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"architect@srimannarayana.dev","password":"ChangeThis@123"}' | jq -r '.token')

# 3. Query indexed architecture runbooks with citations
curl -s -X POST http://localhost:8081/api/v1/chat/ask \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"How are distributed transactions handled?","topK":3}'
```

Replace the example password with a unique password before using this example outside a local test environment.

## Running Tests

```bash
cd backend && ./mvnw test
```

## License

Licensed under the [MIT License](LICENSE).


## Security and Authorization

The application uses stateless JWT authentication with Spring Security and role-based access control.

### Authentication and Access Control

- **Public endpoints:** Registration, login, and application health/info endpoints are accessible without authentication.
- **Authenticated endpoints:** Document ingestion, document access, and chat operations require a valid JWT.
- **Role-based administration:** Administrative and monitoring operations are restricted to users with the `SUPER_ADMIN` role.
- **Password security:** Passwords are hashed using BCrypt.
- **Login protection:** Login attempts are rate-limited using Redis-backed tracking, with an in-memory implementation available as a fallback where configured.

### HTTP Security Responses

The API distinguishes authentication failures from authorization failures:

| HTTP status | Meaning |
|---|---|
| `401 Unauthorized` | Missing, invalid, or expired authentication credentials. |
| `403 Forbidden` | The authenticated user does not have the required role or permission. |

Spring Security permits internal `ERROR` dispatcher requests so that application error handling does not incorrectly convert authorization failures into authentication failures.

### Security Regression Verification

The following checks were performed against the running backend:

| Scenario | Expected | Verified |
|---|---:|---:|
| Monitoring metrics without JWT | 401 | 401 |
| Monitoring metrics with USER JWT | 403 | 403 |
| Document access with USER JWT | 200 | 200 |

The backend verification suite also completed successfully with **38 tests, zero failures, zero errors, and zero skipped tests**.
