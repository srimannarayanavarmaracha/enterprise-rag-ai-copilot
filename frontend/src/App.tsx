
import { useCallback, useEffect, useState } from 'react';
import type { FormEvent } from 'react';

interface KnowledgeDoc {
  id: number;
  title: string;
  chunkCount: number;
  createdAt: string;
}

interface Citation {
  index: number;
  documentTitle: string;
  chunkIndex: number;
  score: number;
  snippet: string;
}

interface RagAnswer {
  answer: string;
  provider: string;
  retrievalLatencyMs: number;
  topMatchScore: number;
  citations: Citation[];
}

interface AuthResponse {
  accessToken: string;
  email: string;
  fullName: string;
}

const API_BASE = import.meta.env.VITE_API_BASE || '';

let refreshPromise: Promise<AuthResponse | null> | null = null;

function refreshSession(): Promise<AuthResponse | null> {
  if (!refreshPromise) {
    refreshPromise = fetch(`${API_BASE}/api/v1/auth/refresh`, {
      method: 'POST',
      credentials: 'include',
      headers: {
        'X-Refresh-Request': '1'
      }
    })
      .then(async (response): Promise<AuthResponse | null> => {
        if (response.status === 401 || response.status === 403) {
          return null;
        }

        if (!response.ok) {
          throw new Error(`Session refresh failed (${response.status}).`);
        }

        const data: AuthResponse = await response.json();

        if (!data.accessToken) {
          throw new Error('Refresh response did not contain an access token.');
        }

        return data;
      })
      .finally(() => {
        refreshPromise = null;
      });
  }

  return refreshPromise;
}

export default function App() {
  const [token, setToken] = useState('');
  const [authInitializing, setAuthInitializing] = useState(true);

  const [isRegistering, setIsRegistering] = useState(false);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fullName, setFullName] = useState('');

  const [docs, setDocs] = useState<KnowledgeDoc[]>([]);
  const [docTitle, setDocTitle] = useState('');
  const [docContent, setDocContent] = useState('');

  const [question, setQuestion] = useState(
    'How does our platform prevent duplicate charges across microservices?'
  );

  const [answer, setAnswer] = useState<RagAnswer | null>(null);

  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  const [authLoading, setAuthLoading] = useState(false);
  const [docsLoading, setDocsLoading] = useState(false);
  const [ingestLoading, setIngestLoading] = useState(false);
  const [chatLoading, setChatLoading] = useState(false);

  const signOut = useCallback(() => {
    setToken('');
    setEmail('');
    setPassword('');
    setFullName('');

    setDocs([]);
    setDocTitle('');
    setDocContent('');

    setAnswer(null);
    setError('');
    setSuccess('');
  }, []);

  async function handleManualSignOut() {
    let revocationConfirmed = false;

    try {
      const headers = new Headers({
        'X-Refresh-Request': '1'
      });

      if (token) {
        headers.set('Authorization', `Bearer ${token}`);
      }

      const response = await fetch(
        `${API_BASE}/api/v1/auth/logout`,
        {
          method: 'POST',
          credentials: 'include',
          headers
        }
      );

      revocationConfirmed = response.ok || response.status === 401;
    } catch {
      revocationConfirmed = false;
    }

    // Always clear this browser's in-memory credentials.
    signOut();

    if (revocationConfirmed) {
      setSuccess('You have signed out.');
    } else {
      setError(
        'You were signed out on this device, but server-side token revocation could not be confirmed. Please try again when the service is available.'
      );
    }
  }

  async function getErrorMessage(response: Response): Promise<string> {
    try {
      const data = await response.json();

      return (
        data.message ||
        data.error ||
        data.detail ||
        `Request failed (${response.status})`
      );
    } catch {
      return `Request failed (${response.status})`;
    }
  }

  // =========================
  // LOGIN / REGISTRATION
  // =========================

  async function handleAuthentication(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    setError('');
    setSuccess('');
    setAuthLoading(true);

    try {
      const endpoint = isRegistering
        ? '/api/v1/auth/register'
        : '/api/v1/auth/login';

      const payload = isRegistering
        ? {
            email: email.trim(),
            password,
            fullName: fullName.trim()
          }
        : {
            email: email.trim(),
            password
          };

      const response = await fetch(`${API_BASE}${endpoint}`, {
        method: 'POST',
        credentials: 'include',
        headers: {
          'Content-Type': 'application/json'
        },
        body: JSON.stringify(payload)
      });

      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      const data: AuthResponse = await response.json();

      if (!data.accessToken) {
        throw new Error('Authentication response did not contain an access token.');
      }

      setToken(data.accessToken);
      setEmail(data.email);
      setFullName(data.fullName);

      setPassword('');
      setError('');

      setSuccess(
        isRegistering
          ? 'Account created successfully!'
          : 'Login successful!'
      );
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Unable to authenticate. Please try again.'
      );
    } finally {
      setAuthLoading(false);
    }
  }

  // =========================
  // LOAD USER DOCUMENTS
  // =========================

  const authorizedFetch = useCallback(async (
    url: string,
    init: RequestInit = {}
  ): Promise<Response> => {
    const send = (jwt: string) => {
      const headers = new Headers(init.headers);
      headers.set('Authorization', `Bearer ${jwt}`);

      return fetch(url, {
        ...init,
        credentials: 'include',
        headers
      });
    };

    const initialToken = token;
    let response = await send(initialToken);

    if (response.status !== 401) {
      return response;
    }

    const refreshed = await refreshSession();

    if (!refreshed) {
      signOut();
      setError('Your session has expired. Please sign in again.');
      return response;
    }

    setToken(refreshed.accessToken);
    setEmail(refreshed.email);
    setFullName(refreshed.fullName);

    response = await send(refreshed.accessToken);

    if (response.status === 401) {
      signOut();
      setError('Your session has expired. Please sign in again.');
    }

    return response;
  }, [token, signOut]);

  const loadDocs = useCallback(async () => {
    setDocsLoading(true);

    try {
      const response = await authorizedFetch(`${API_BASE}/api/v1/documents`);

      if (response.status === 401) {
        return;
      }

      if (response.status === 403) {
        setError('You do not have permission to perform this action.');
        return;
      }

      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      const data: KnowledgeDoc[] = await response.json();
      setDocs(data);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Unable to load documents.'
      );
    } finally {
      setDocsLoading(false);
    }
  }, [authorizedFetch]);

  useEffect(() => {
    let active = true;

    refreshSession()
      .then((session) => {
        if (!active || !session) {
          return;
        }

        setToken(session.accessToken);
        setEmail(session.email);
        setFullName(session.fullName);
      })
      .catch(() => {
        if (active) {
          setError('Unable to restore your session. Please try signing in again.');
        }
      })
      .finally(() => {
        if (active) {
          setAuthInitializing(false);
        }
      });

    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (token) {
      loadDocs();
    }
  }, [token, loadDocs]);

  // =========================
  // INGEST TEXT DOCUMENT
  // =========================

  async function ingestText(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    setError('');
    setSuccess('');

    if (!docTitle.trim() || !docContent.trim()) {
      setError('Document title and content are required.');
      return;
    }

    setIngestLoading(true);

    try {
      const response = await authorizedFetch(
        `${API_BASE}/api/v1/documents/text`,
        {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json'
          },
          body: JSON.stringify({
            title: docTitle.trim(),
            content: docContent.trim()
          })
        }
      );

      if (response.status === 401) {
        return;
      }

      if (response.status === 403) {
        setError('You do not have permission to perform this action.');
        return;
      }

      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      setDocTitle('');
      setDocContent('');

      setSuccess('Document ingested successfully.');

      await loadDocs();
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Document ingestion failed.'
      );
    } finally {
      setIngestLoading(false);
    }
  }

  // =========================
  // ASK RAG COPILOT
  // =========================

  async function askCopilot(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    setError('');
    setSuccess('');
    setAnswer(null);

    if (!question.trim()) {
      setError('Please enter a question.');
      return;
    }

    setChatLoading(true);

    try {
      const response = await authorizedFetch(`${API_BASE}/api/v1/chat/ask`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json'
        },
        body: JSON.stringify({
          question: question.trim(),
          topK: 3
        })
      });

      if (response.status === 401) {
        return;
      }

      if (response.status === 403) {
        setError('You do not have permission to perform this action.');
        return;
      }

      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      const data: RagAnswer = await response.json();
      setAnswer(data);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Unable to process your question.'
      );
    } finally {
      setChatLoading(false);
    }
  }

  // =========================
  // AUTHENTICATION SCREEN
  // =========================

  if (authInitializing) {
    return (
      <div className="container" style={{ maxWidth: 440, marginTop: 60 }}>
        <div className="card">
          <h1 style={{ marginTop: 0 }}>Enterprise RAG Copilot</h1>
          <p>Restoring your session...</p>
        </div>
      </div>
    );
  }

  if (!token) {
    return (
      <div
        className="container"
        style={{
          maxWidth: 440,
          marginTop: 60
        }}
      >
        <div className="card">
          <h1 style={{ marginTop: 0 }}>
            Enterprise RAG Copilot
          </h1>

          <p style={{ color: '#475569', fontSize: 14 }}>
            {isRegistering
              ? 'Create your account to get started.'
              : 'Sign in to access your knowledge base.'}
          </p>

          <form onSubmit={handleAuthentication}>
            {isRegistering && (
              <>
                <label>Full Name</label>

                <input
                  className="input"
                  type="text"
                  placeholder="Enter your full name"
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                  required
                />
              </>
            )}

            <label>Email</label>

            <input
              className="input"
              type="email"
              placeholder="Enter your email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
            />

            <label>Password</label>

            <input
              className="input"
              type="password"
              placeholder="Enter your password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              minLength={isRegistering ? 12 : undefined}
              required
            />

            {error && (
              <p style={{ color: '#b91c1c', fontSize: 13 }}>
                {error}
              </p>
            )}

            {success && (
              <p style={{ color: '#15803d', fontSize: 13 }}>
                {success}
              </p>
            )}

            <button
              className="btn"
              type="submit"
              disabled={authLoading}
            >
              {authLoading
                ? 'Please wait...'
                : isRegistering
                  ? 'Create Account'
                  : 'Sign In'}
            </button>
          </form>

          <p style={{ marginTop: 18, fontSize: 14 }}>
            {isRegistering
              ? 'Already have an account?'
              : "Don't have an account?"}

            {' '}

            <button
              type="button"
              onClick={() => {
                setIsRegistering(!isRegistering);
                setError('');
                setSuccess('');
              }}
              style={{
                border: 'none',
                background: 'none',
                color: '#2563eb',
                cursor: 'pointer',
                fontWeight: 600
              }}
            >
              {isRegistering ? 'Sign In' : 'Register'}
            </button>
          </p>
        </div>
      </div>
    );
  }

  // =========================
  // MAIN APPLICATION
  // =========================

  return (
    <div className="container">
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          marginBottom: 20
        }}
      >
        <div>
          <h1 style={{ margin: 0 }}>
            Enterprise RAG & Citation Copilot
          </h1>

          <p style={{ margin: '4px 0 0', color: '#475569' }}>
            Spring Boot + Spring AI + Hybrid Vector/Lexical Retrieval
          </p>
        </div>

        <button className="btn" onClick={handleManualSignOut}>
          Sign Out
        </button>
      </div>

      {error && (
        <div
          role="alert"
          style={{
            padding: 12,
            marginBottom: 16,
            background: '#fef2f2',
            color: '#b91c1c',
            borderRadius: 8
          }}
        >
          {error}
        </div>
      )}

      {success && (
        <div
          role="status"
          style={{
            padding: 12,
            marginBottom: 16,
            background: '#f0fdf4',
            color: '#15803d',
            borderRadius: 8
          }}
        >
          {success}
        </div>
      )}

      <div className="grid">
        {/* KNOWLEDGE BASE */}

        <div className="card">
          <h2 style={{ marginTop: 0 }}>
            Knowledge Base
          </h2>

          <form onSubmit={ingestText}>
            <label>Document Title</label>

            <input
              className="input"
              placeholder="e.g. sql-tuning.md"
              value={docTitle}
              onChange={(e) => setDocTitle(e.target.value)}
              required
            />

            <label>Content</label>

            <textarea
              className="textarea"
              rows={5}
              placeholder="Paste runbook or architecture notes..."
              value={docContent}
              onChange={(e) => setDocContent(e.target.value)}
              required
            />

            <button
              className="btn"
              type="submit"
              disabled={ingestLoading}
            >
              {ingestLoading
                ? 'Ingesting...'
                : 'Ingest & Vectorize'}
            </button>
          </form>

          <hr
            style={{
              margin: '16px 0',
              border: 'none',
              borderTop: '1px solid #e2e8f0'
            }}
          />

          <h3 style={{ margin: '0 0 8px' }}>
            Indexed Documents ({docs.length})
          </h3>

          {docsLoading && <p>Loading documents...</p>}

          {!docsLoading && docs.length === 0 && (
            <p style={{ color: '#64748b', fontSize: 13 }}>
              No documents uploaded yet.
            </p>
          )}

          {docs.map((doc) => (
            <div
              key={doc.id}
              style={{
                padding: '6px 0',
                borderBottom: '1px solid #f1f5f9',
                fontSize: 13
              }}
            >
              <strong>{doc.title}</strong>
              {' '}({doc.chunkCount} chunks)
            </div>
          ))}
        </div>

        {/* RAG CHAT */}

        <div className="card">
          <h2 style={{ marginTop: 0 }}>
            Ask the Knowledge Base
          </h2>

          <form onSubmit={askCopilot}>
            <input
              className="input"
              value={question}
              onChange={(e) => setQuestion(e.target.value)}
              placeholder="Ask a question about your documents..."
              required
            />

            <button
              className="btn"
              type="submit"
              disabled={chatLoading}
            >
              {chatLoading
                ? 'Processing...'
                : 'Run Hybrid Retrieval & Synthesize'}
            </button>
          </form>

          {answer && (
            <div style={{ marginTop: 20 }}>
              <div
                style={{
                  fontSize: 12,
                  color: '#475569',
                  marginBottom: 8
                }}
              >
                Provider: <strong>{answer.provider}</strong>
                {' | '}
                Retrieval Latency:{' '}
                <strong>{answer.retrievalLatencyMs} ms</strong>
                {' | '}
                Top Score:{' '}
                <strong>
                  {Number(answer.topMatchScore).toFixed(3)}
                </strong>
              </div>

              <div
                style={{
                  whiteSpace: 'pre-wrap',
                  lineHeight: 1.5,
                  background: '#f8fafc',
                  padding: 14,
                  borderRadius: 8
                }}
              >
                {answer.answer}
              </div>

              <h3>
                Citations ({answer.citations?.length ?? 0})
              </h3>

              {answer.citations?.map((citation) => (
                <div
                  className="citation"
                  key={citation.index}
                >
                  <strong>
                    [{citation.index}] {citation.documentTitle}
                  </strong>

                  {' '}
                  (chunk #{citation.chunkIndex}, score{' '}
                  {Number(citation.score).toFixed(3)})

                  <div
                    style={{
                      marginTop: 4,
                      color: '#334155'
                    }}
                  >
                    {citation.snippet}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
