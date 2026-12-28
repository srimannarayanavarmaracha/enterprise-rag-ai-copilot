import { useCallback, useEffect, useRef, useState } from 'react';
import type { DragEvent, FormEvent } from 'react';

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
const MAX_UPLOAD_BYTES = 15 * 1024 * 1024;

let refreshPromise: Promise<AuthResponse | null> | null = null;

function refreshSession(): Promise<AuthResponse | null> {
  if (!refreshPromise) {
    refreshPromise = fetch(`${API_BASE}/api/v1/auth/refresh`, {
      method: 'POST',
      credentials: 'include',
      headers: { 'X-Refresh-Request': '1' }
    })
      .then(async (response): Promise<AuthResponse | null> => {
        if (response.status === 401 || response.status === 403) return null;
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

function initials(name: string, email: string): string {
  const source = name.trim() || email;
  return source
    .split(/[\s@._-]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part[0].toUpperCase())
    .join('');
}

function formatDate(value: string): string {
  if (!value) return 'Indexed document';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return 'Indexed document';
  return date.toLocaleDateString(undefined, {
    day: 'numeric',
    month: 'short',
    year: 'numeric'
  });
}

export default function App() {
  const [token, setToken] = useState('');
  const [authInitializing, setAuthInitializing] = useState(true);
  const [isRegistering, setIsRegistering] = useState(false);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [fullName, setFullName] = useState('');

  const [docs, setDocs] = useState<KnowledgeDoc[]>([]);
  const [docTitle, setDocTitle] = useState('');
  const [docContent, setDocContent] = useState('');
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [isDragging, setIsDragging] = useState(false);
  const [showTextForm, setShowTextForm] = useState(false);

  const [question, setQuestion] = useState(
    'How does our platform prevent duplicate charges across microservices?'
  );
  const [answer, setAnswer] = useState<RagAnswer | null>(null);

  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const [authLoading, setAuthLoading] = useState(false);
  const [docsLoading, setDocsLoading] = useState(false);
  const [ingestLoading, setIngestLoading] = useState(false);
  const [uploadLoading, setUploadLoading] = useState(false);
  const [deletingDocumentId, setDeletingDocumentId] = useState<number | null>(null);
  const [chatLoading, setChatLoading] = useState(false);
  const [activeWorkspace, setActiveWorkspace] = useState('overview');

  const fileInputRef = useRef<HTMLInputElement>(null);

  const signOut = useCallback(() => {
    setToken('');
    setEmail('');
    setPassword('');
    setFullName('');
    setDocs([]);
    setDocTitle('');
    setDocContent('');
    setSelectedFile(null);
    setAnswer(null);
    setError('');
    setSuccess('');
  }, []);

  async function handleManualSignOut() {
    let revocationConfirmed = false;

    try {
      const headers = new Headers({ 'X-Refresh-Request': '1' });
      if (token) headers.set('Authorization', `Bearer ${token}`);

      const response = await fetch(`${API_BASE}/api/v1/auth/logout`, {
        method: 'POST',
        credentials: 'include',
        headers
      });

      revocationConfirmed = response.ok || response.status === 401;
    } catch {
      revocationConfirmed = false;
    }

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
        headers: { 'Content-Type': 'application/json' },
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
        isRegistering ? 'Account created successfully!' : 'Login successful!'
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

    let response = await send(token);
    if (response.status !== 401) return response;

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

      if (response.status === 401) return;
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
        err instanceof Error ? err.message : 'Unable to load documents.'
      );
    } finally {
      setDocsLoading(false);
    }
  }, [authorizedFetch]);
  async function deleteDocument(doc: KnowledgeDoc) {
    if (deletingDocumentId !== null) return;

    const confirmed = window.confirm(
      `Delete "${doc.title}"?\n\nThis permanently removes the document and its indexed chunks. This action cannot be undone.`
    );

    if (!confirmed) return;

    setError('');
    setSuccess('');
    setDeletingDocumentId(doc.id);

    try {
      const response = await authorizedFetch(
        `${API_BASE}/api/v1/documents/${doc.id}`,
        { method: 'DELETE' }
      );

      if (response.status === 401) return;

      if (response.status === 403) {
        setError('You do not have permission to delete this document.');
        return;
      }

      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      setSuccess(`"${doc.title}" was deleted successfully.`);
      await loadDocs();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : 'Document deletion failed.'
      );
    } finally {
      setDeletingDocumentId(null);
    }
  }

  useEffect(() => {
    let active = true;

    refreshSession()
      .then((session) => {
        if (!active || !session) return;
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
        if (active) setAuthInitializing(false);
      });

    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (token) loadDocs();
  }, [token, loadDocs]);

  useEffect(() => {
    const updateActiveWorkspace = () => {
      const knowledge = document.getElementById('knowledge');
      const copilot = document.getElementById('copilot');
      const marker = window.scrollY + Math.min(window.innerHeight * 0.28, 180);
      const atPageBottom =
        window.innerHeight + window.scrollY >=
        document.documentElement.scrollHeight - 8;

      let nextWorkspace = 'overview';

      if (atPageBottom) {
        nextWorkspace = 'copilot';
      } else if (
        copilot &&
        copilot.getBoundingClientRect().top + window.scrollY <= marker
      ) {
        nextWorkspace = 'copilot';
      } else if (
        knowledge &&
        knowledge.getBoundingClientRect().top + window.scrollY <= marker
      ) {
        nextWorkspace = 'knowledge';
      }

      setActiveWorkspace((current) =>
        current === nextWorkspace ? current : nextWorkspace
      );
    };

    updateActiveWorkspace();
    window.addEventListener('scroll', updateActiveWorkspace, { passive: true });
    window.addEventListener('resize', updateActiveWorkspace);

    return () => {
      window.removeEventListener('scroll', updateActiveWorkspace);
      window.removeEventListener('resize', updateActiveWorkspace);
    };
  }, []);
  function validateFile(file: File): boolean {
    const extension = file.name.split('.').pop()?.toLowerCase();

    if (!['pdf', 'txt'].includes(extension || '')) {
      setError('Please select a PDF or TXT file.');
      return false;
    }

    if (file.size === 0) {
      setError('The selected file is empty.');
      return false;
    }

    if (file.size > MAX_UPLOAD_BYTES) {
      setError('The selected file exceeds the 15 MiB upload limit.');
      return false;
    }

    setError('');
    setSuccess('');
    setSelectedFile(file);
    return true;
  }

  function handleFileSelection(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (file) validateFile(file);
    e.target.value = '';
  }

  function handleDragOver(e: DragEvent<HTMLDivElement>) {
    e.preventDefault();
    setIsDragging(true);
  }

  function handleDragLeave(e: DragEvent<HTMLDivElement>) {
    e.preventDefault();
    setIsDragging(false);
  }

  function handleDrop(e: DragEvent<HTMLDivElement>) {
    e.preventDefault();
    setIsDragging(false);
    const file = e.dataTransfer.files?.[0];
    if (file) validateFile(file);
  }

  async function uploadFile() {
    if (!selectedFile) {
      setError('Choose a PDF or TXT file first.');
      return;
    }

    setError('');
    setSuccess('');
    setUploadLoading(true);

    try {
      const formData = new FormData();
      formData.append('file', selectedFile);

      const response = await authorizedFetch(
        `${API_BASE}/api/v1/documents/upload`,
        {
          method: 'POST',
          body: formData
        }
      );

      if (response.status === 401) return;
      if (response.status === 403) {
        setError('You do not have permission to upload documents.');
        return;
      }
      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      const uploadedName = selectedFile.name;
      setSelectedFile(null);
      setSuccess(`"${uploadedName}" was uploaded and indexed successfully.`);
      await loadDocs();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : 'Document upload failed.'
      );
    } finally {
      setUploadLoading(false);
    }
  }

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
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            title: docTitle.trim(),
            content: docContent.trim()
          })
        }
      );

      if (response.status === 401) return;
      if (response.status === 403) {
        setError('You do not have permission to perform this action.');
        return;
      }
      if (!response.ok) {
        throw new Error(await getErrorMessage(response));
      }

      setDocTitle('');
      setDocContent('');
      setSuccess('Text document ingested successfully.');
      await loadDocs();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : 'Document ingestion failed.'
      );
    } finally {
      setIngestLoading(false);
    }
  }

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
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          question: question.trim(),
          topK: 3
        })
      });

      if (response.status === 401) return;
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
        err instanceof Error ? err.message : 'Unable to process your question.'
      );
    } finally {
      setChatLoading(false);
    }
  }

  function navigateTo(section: string) {
    setActiveWorkspace(section);
    document.getElementById(section)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  const totalChunks = docs.reduce((sum, doc) => sum + doc.chunkCount, 0);
  const displayName = fullName.trim() || email.split('@')[0] || 'User';

  if (authInitializing) {
    return (
      <div className="loading-screen">
        <div className="loading-card">
          <div className="brand-mark" style={{ margin: '0 auto 18px' }}>R</div>
          <div className="spinner" />
          <h2 style={{ marginBottom: 5 }}>Preparing your workspace</h2>
          <p style={{ color: '#85899d', fontSize: 13 }}>
            Securely restoring your session...
          </p>
        </div>
      </div>
    );
  }

  if (!token) {
    return (
      <div className="auth-page">
        <section className="auth-visual">
          <div className="brand">
            <div className="brand-mark">R</div>
            <div>
              <div className="brand-name">NEXUS AI</div>
              <span className="brand-caption">Knowledge intelligence</span>
            </div>
          </div>

          <div className="auth-hero">
            <div className="eyebrow" style={{ color: '#b4a6ff' }}>
              ENTERPRISE KNOWLEDGE, REIMAGINED
            </div>
            <h1>Turn your documents into intelligent answers.</h1>
            <p>
              Bring your knowledge together. Ask better questions, discover
              relevant context, and get answers grounded in your own sources.
            </p>
            <div className="auth-feature">
              <span>✦</span> Hybrid vector and lexical retrieval
            </div>
            <div className="auth-feature">
              <span>⌁</span> Source-grounded answers with citations
            </div>
            <div className="auth-feature">
              <span>◈</span> Secure, tenant-aware knowledge access
            </div>
          </div>

          <div className="auth-footnote">
            Built with Java · Spring Boot · React · PostgreSQL
          </div>
        </section>

        <section className="auth-form-side">
          <div className="auth-card">
            <div className="brand-mark" style={{ marginBottom: 24 }}>R</div>
            <div className="eyebrow">YOUR KNOWLEDGE WORKSPACE</div>
            <h2>{isRegistering ? 'Create your account' : 'Welcome back'}</h2>
            <p>
              {isRegistering
                ? 'Set up your account and start building your knowledge base.'
                : 'Sign in to continue to your intelligent workspace.'}
            </p>

            {error && <div className="alert alert-error" role="alert">{error}</div>}
            {success && <div className="alert alert-success" role="status">{success}</div>}

            <form onSubmit={handleAuthentication}>
              {isRegistering && (
                <>
                  <label htmlFor="fullName">Full name</label>
                  <input
                    id="fullName"
                    className="input"
                    type="text"
                    placeholder="Enter your full name"
                    value={fullName}
                    onChange={(e) => setFullName(e.target.value)}
                    autoComplete="name"
                    required
                  />
                </>
              )}

              <label htmlFor="email">Email address</label>
              <input
                id="email"
                className="input"
                type="email"
                placeholder="you@example.com"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                autoComplete="email"
                required
              />

              <label htmlFor="password">Password</label>
              <div className="auth-password-field">
                <input
                  id="password"
                  className="input auth-password-input"
                  type={showPassword ? 'text' : 'password'}
                  placeholder="Enter your password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  autoComplete={isRegistering ? 'new-password' : 'current-password'}
                  minLength={isRegistering ? 12 : undefined}
                  required
                />
                <button
                  className="password-toggle"
                  type="button"
                  onClick={() => setShowPassword(!showPassword)}
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                  aria-pressed={showPassword}
                >
                  {showPassword ? 'Hide' : 'Show'}
                </button>
              </div>

              <button className="btn" type="submit" disabled={authLoading}>
                {authLoading
                  ? 'Please wait...'
                  : isRegistering
                    ? 'Create account →'
                    : 'Sign in to workspace →'}
              </button>
            </form>

            <p className="auth-switch">
              {isRegistering
                ? 'Already have an account?'
                : "Don't have an account?"}
              {' '}
              <button
                type="button"
                onClick={() => {
                  setIsRegistering(!isRegistering);
                  setShowPassword(false);
                  setError('');
                  setSuccess('');
                }}
              >
                {isRegistering ? 'Sign in' : 'Create account'}
              </button>
            </p>
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">R</div>
          <div>
            <div className="brand-name">NEXUS AI</div>
            <span className="brand-caption">Knowledge intelligence</span>
          </div>
        </div>

        <div className="nav-caption">Workspace</div>
        <nav className="nav-list" aria-label="Main navigation">
          <button className={activeWorkspace === 'overview' ? 'nav-link active' : 'nav-link'} onClick={() => navigateTo('overview')}>
            <span className="nav-icon">⌂</span> Overview
          </button>
          <button className={activeWorkspace === 'knowledge' ? 'nav-link active' : 'nav-link'} onClick={() => navigateTo('knowledge')}>
            <span className="nav-icon">▤</span> Knowledge base
          </button>
          <button className={activeWorkspace === 'copilot' ? 'nav-link active' : 'nav-link'} onClick={() => navigateTo('copilot')}>
            <span className="nav-icon">✧</span> AI copilot
          </button>
        </nav>

        <div className="sidebar-spacer" />

        <div className="sidebar-note">
          <strong>Grounded intelligence</strong>
          <p>Answers are retrieved from your indexed knowledge and returned with source citations.</p>
        </div>

        <div className="profile-row">
          <div className="avatar">{initials(fullName, email)}</div>
          <div style={{ minWidth: 0, flex: 1 }}>
            <div className="profile-name">{displayName}</div>
            <div className="profile-email">{email}</div>
          </div>
          <button
            type="button"
            onClick={handleManualSignOut}
            title="Sign out"
            aria-label="Sign out"
            style={{
              border: 0,
              background: 'transparent',
              color: '#aaa8c0',
              fontSize: 17,
              padding: 7
            }}
          >
            ↗
          </button>
        </div>
      </aside>

      <main className="main-area" data-workspace={activeWorkspace}>
        <header className="topbar" id="overview">
          <div>
            <div className="eyebrow">YOUR INTELLIGENCE HUB</div>
            <h1 className="page-title">Knowledge workspace</h1>
            <p className="page-subtitle">
              Bring your knowledge together. Ask questions. Find answers.
            </p>
          </div>
          <div className="topbar-actions">
            <div className="status-pill">
              <span className="status-dot" />
              Signed in
            </div>
            <button
              className="btn btn-secondary"
              type="button"
              onClick={handleManualSignOut}
            >
              Sign out
            </button>
          </div>
        </header>

        {error && <div className="alert alert-error" role="alert">{error}</div>}
        {success && <div className="alert alert-success" role="status">{success}</div>}

        <section className="stats-grid" aria-label="Knowledge base statistics">
          <div className="stat-card">
            <div className="stat-icon">▤</div>
            <div>
              <div className="stat-value">{docs.length}</div>
              <div className="stat-label">Indexed documents</div>
            </div>
          </div>
          <div className="stat-card">
            <div className="stat-icon">◫</div>
            <div>
              <div className="stat-value">{totalChunks}</div>
              <div className="stat-label">Knowledge chunks</div>
            </div>
          </div>
          <div className="stat-card">
            <div className="stat-icon">✧</div>
            <div>
              <div className="stat-value">Hybrid</div>
              <div className="stat-label">Retrieval strategy</div>
            </div>
          </div>
        </section>

        <div className="workspace-grid">
          <section className="panel" id="knowledge">
            <div className="panel-header">
              <div>
                <div className="panel-kicker">YOUR DATA</div>
                <h2 className="panel-title">Knowledge base</h2>
                <p className="panel-description">
                  Upload source material to build your searchable knowledge.
                </p>
              </div>
              <span className="count-pill">{docs.length} files</span>
            </div>

            <div
              className={isDragging ? 'upload-zone is-dragging' : 'upload-zone'}
              onDragOver={handleDragOver}
              onDragLeave={handleDragLeave}
              onDrop={handleDrop}
            >
              <div className="upload-icon">↑</div>
              <p className="upload-title">Drop your documents here</p>
              <p className="upload-help">PDF or TXT · Maximum file size 15 MiB</p>
              <input
                ref={fileInputRef}
                id="document-file"
                className="file-input"
                type="file"
                accept=".pdf,.txt,application/pdf,text/plain"
                onChange={handleFileSelection}
              />
              <label
                htmlFor="document-file"
                className="btn btn-secondary"
                style={{ margin: 0, cursor: 'pointer' }}
              >
                Browse files
              </label>
            </div>

            {selectedFile && (
              <div className="document-item" style={{ marginTop: 12 }}>
                <div className="document-icon">▧</div>
                <div style={{ minWidth: 0, flex: 1 }}>
                  <div className="document-name">{selectedFile.name}</div>
                  <div className="document-meta">
                    {(selectedFile.size / 1024).toFixed(1)} KB · Ready to upload
                  </div>
                </div>
                <button
                  className="btn"
                  type="button"
                  onClick={uploadFile}
                  disabled={uploadLoading}
                  style={{ padding: '8px 11px', minHeight: 36 }}
                >
                  {uploadLoading ? 'Uploading...' : 'Upload'}
                </button>
                <button
                  type="button"
                  aria-label="Remove selected file"
                  onClick={() => setSelectedFile(null)}
                  style={{
                    border: 0,
                    background: 'transparent',
                    color: '#88899a',
                    padding: 5,
                    fontSize: 17
                  }}
                >
                  ×
                </button>
              </div>
            )}

            <div className="divider-label">OR ADD TEXT</div>

            <button
              className="btn btn-secondary"
              type="button"
              onClick={() => setShowTextForm(!showTextForm)}
              style={{ width: '100%', marginBottom: showTextForm ? 16 : 0 }}
            >
              {showTextForm ? '− Hide text editor' : '+ Add a text document'}
            </button>

            {showTextForm && (
              <form onSubmit={ingestText} style={{ marginTop: 15 }}>
                <label htmlFor="docTitle">Document title</label>
                <input
                  id="docTitle"
                  className="input"
                  placeholder="e.g. architecture-decisions.md"
                  value={docTitle}
                  onChange={(e) => setDocTitle(e.target.value)}
                  required
                />

                <label htmlFor="docContent">Document content</label>
                <textarea
                  id="docContent"
                  className="textarea"
                  rows={5}
                  placeholder="Paste technical notes, runbooks, or architecture documentation..."
                  value={docContent}
                  onChange={(e) => setDocContent(e.target.value)}
                  required
                />

                <button className="btn" type="submit" disabled={ingestLoading}>
                  {ingestLoading ? 'Indexing...' : 'Ingest text document →'}
                </button>
              </form>
            )}

            <div className="divider-label">INDEXED SOURCES</div>

            <div className="panel-header" style={{ marginBottom: 12 }}>
              <div>
                <h3 style={{ margin: 0, fontSize: 14 }}>Your documents</h3>
                <p className="panel-description">Sources available for retrieval</p>
              </div>
              <button
                type="button"
                className="btn btn-secondary"
                onClick={loadDocs}
                disabled={docsLoading}
                style={{ minHeight: 34, padding: '7px 10px', fontSize: 11 }}
              >
                {docsLoading ? 'Loading...' : '↻ Refresh'}
              </button>
            </div>

            {docsLoading && docs.length === 0 && (
              <div className="empty-state">Loading your documents...</div>
            )}

            {!docsLoading && docs.length === 0 && (
              <div className="empty-state">
                No indexed documents yet. Upload a PDF or TXT file to get started.
              </div>
            )}

            <div className="document-list">
              {docs.map((doc) => (
                <div className="document-item" key={doc.id}>
                  <div className="document-icon">▤</div>
                  <div className="document-copy">
                    <div className="document-name" title={doc.title}>{doc.title}</div>
                    <div className="document-meta">
                      {doc.chunkCount} chunks · {formatDate(doc.createdAt)}
                    </div>
                  </div>
                  <button
                    type="button"
                    className="document-delete-button"
                    onClick={() => deleteDocument(doc)}
                    disabled={deletingDocumentId !== null}
                    aria-label={`Delete ${doc.title}`}
                    title={`Delete ${doc.title}`}
                  >
                    {deletingDocumentId === doc.id ? 'Deleting...' : 'Delete'}
                  </button>
                </div>
              ))}
            </div>
          </section>

          <section className="panel copilot-panel" id="copilot">
            <div className="panel-header">
              <div className="copilot-heading">
                <div className="copilot-avatar">✧</div>
                <div>
                  <div className="panel-kicker">RETRIEVAL AUGMENTED GENERATION</div>
                  <h2 className="panel-title">Your AI copilot</h2>
                  <p className="panel-description">
                    Ask questions grounded in your indexed documents.
                  </p>
                </div>
              </div>
            </div>

            <div className="prompt-chips" aria-label="Suggested questions">
              {[
                'Explain the system architecture',
                'What are the security controls?',
                'Summarize the key decisions'
              ].map((prompt) => (
                <button
                  type="button"
                  className="prompt-chip"
                  key={prompt}
                  onClick={() => setQuestion(prompt)}
                >
                  {prompt}
                </button>
              ))}
            </div>

            <form onSubmit={askCopilot}>
              <label htmlFor="question">Your question</label>
              <div className="question-box">
                <textarea
                  id="question"
                  value={question}
                  onChange={(e) => setQuestion(e.target.value)}
                  placeholder="Ask something about your knowledge base..."
                  required
                />
                <div className="question-footer">
                  <span className="question-hint">
                    Hybrid search · Top 3 retrieved chunks
                  </span>
                  <button className="btn" type="submit" disabled={chatLoading}>
                    {chatLoading ? 'Thinking...' : 'Ask copilot ✧'}
                  </button>
                </div>
              </div>
            </form>

            {chatLoading && (
              <div className="answer-card" role="status">
                <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                  <div className="spinner" />
                  <div>
                    <strong style={{ color: '#45415f', fontSize: 13 }}>
                      Searching your knowledge
                    </strong>
                    <p style={{ margin: '4px 0 0', color: '#9290a5', fontSize: 11 }}>
                      Retrieving relevant context and preparing your answer...
                    </p>
                  </div>
                </div>
              </div>
            )}

            {answer && (
              <div className="answer-card" aria-live="polite">
                <div className="answer-heading">
                  <h3>✧ Generated answer</h3>
                  <span className="count-pill">Source grounded</span>
                </div>

                <div className="metrics-row">
                  <span className="metric-pill">
                    Provider: <strong>{answer.provider}</strong>
                  </span>
                  <span className="metric-pill">
                    Retrieval: <strong>{answer.retrievalLatencyMs} ms</strong>
                  </span>
                  <span className="metric-pill">
                    Top score: <strong>{Number(answer.topMatchScore).toFixed(3)}</strong>
                  </span>
                </div>

                <div className="answer-text">{answer.answer}</div>

                <div className="divider-label">
                  SOURCES · {answer.citations?.length ?? 0}
                </div>

                {answer.citations?.length ? (
                  <div className="citation-list">
                    {answer.citations.map((citation) => (
                      <div className="citation" key={citation.index}>
                        <strong>
                          [{citation.index}] {citation.documentTitle}
                        </strong>
                        <div style={{ margin: '4px 0 7px', color: '#8d8ba0' }}>
                          Chunk #{citation.chunkIndex} · Relevance score{' '}
                          {Number(citation.score).toFixed(3)}
                        </div>
                        {citation.snippet}
                      </div>
                    ))}
                  </div>
                ) : (
                  <div className="empty-state">
                    No source citations were returned for this answer.
                  </div>
                )}
              </div>
            )}

            {!answer && !chatLoading && (
              <div className="empty-state" style={{ marginTop: 20, padding: 25 }}>
                <div style={{ fontSize: 24, marginBottom: 9, color: '#8975ec' }}>✧</div>
                <strong style={{ color: '#65647b' }}>Your next insight starts here</strong>
                <p style={{ margin: '7px 0 0', fontSize: 11 }}>
                  Ask a question to retrieve relevant passages and generate a cited answer.
                </p>
              </div>
            )}
          </section>
        </div>

        <footer style={{
          display: 'flex',
          justifyContent: 'space-between',
          flexWrap: 'wrap',
          gap: 10,
          marginTop: 27,
          padding: '17px 3px',
          borderTop: '1px solid #e9eaf1',
          color: '#999bad',
          fontSize: 10
        }}>
          <span>NEXUS AI · Enterprise RAG & Citation Copilot</span>
          <span>Spring Boot · React · PostgreSQL · pgvector</span>
        </footer>
      </main>
    </div>
  );
}
