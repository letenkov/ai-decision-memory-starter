export interface Decision {
  id: string;
  version: number;
  owner: string;
  choice: string;
  reason: string;
  alternatives: { option: string; rejection: string }[];
  source: string;
  quote: string;
  approvedOn: string;
  period: string;
  reviewOn: string;
  assumptions: { statement: string; metric: string }[];
  metrics: { code: string; unit: string; op: string; target: string; baseline: string | null }[];
}

export interface RegistryItem {
  id: string;
  version: number;
  owner: string;
  choice: string;
  reviewOn: string;
  approved: boolean;
}

export interface CalendarItem {
  id: string;
  version: number;
  reviewOn: string;
  approved: boolean;
  overdue: boolean;
}

export interface AuditEvent {
  actor: string;
  action: string;
  entityId: string;
  version: number;
  at: string;
}

export interface LessonMatch {
  id: string;
  reviewId: string;
  decisionId: string;
  text: string;
  approvedBy: string;
  approvedAt: string;
}

export interface Review {
  reviewId: string;
  version: number;
  rule: string;
  status: string;
  results: {
    code: string;
    status: string;
    error: string | null;
    lines: number[];
    actual: number | null;
    savingPercent: string | null;
  }[];
  assumptions: { metric: string; status: string }[];
}

export interface Claim {
  field: string;
  value: string | null;
  sourceId: string;
  quote: string | null;
}

export interface Extraction {
  claims: Claim[];
  provider: string;
  model: string;
  promptVersion: string;
  latencyMs: number;
  inputTokens: number;
  outputTokens: number;
}

export interface Retrospective {
  observations: { fact: string; source: string }[];
  explanations: { text: string; source: string }[];
  questions: string[];
  reviewId: string;
  decisionId: string;
  provider: string;
  model: string;
  promptVersion: string;
  latencyMs: number;
  inputTokens: number;
  outputTokens: number;
}

export interface DecisionSearch {
  query: string;
  mode: 'postgres' | 'semantic';
  engine: string;
  results: { id: string; version: number; choice: string; score: number }[];
}

let token = localStorage.getItem('dm.token') ?? '';

export function getToken(): string {
  return token;
}

export function setToken(value: string): void {
  token = value;
  localStorage.setItem('dm.token', value);
}

async function request<T>(method: string, path: string, body?: unknown, key?: string): Promise<T> {
  const response = await fetch(path, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...(key ? { 'Idempotency-Key': key } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  if (!response.ok) {
    let message = `HTTP ${response.status}`;
    try {
      const error = JSON.parse(text) as { code: string; message: string };
      message = `HTTP ${response.status} ${error.code}: ${error.message}`;
    } catch {
      // Keep the plain status when the body is not an Error object.
    }
    throw new Error(message);
  }
  return JSON.parse(text) as T;
}

export const api = {
  evidence: (id: string, text: string, key: string) =>
    request<{ id: string; text: string }>('POST', '/api/v1/evidence', { id, text }, key),
  submit: (card: unknown, key: string) => request<Decision>('POST', '/api/v1/decisions', card, key),
  extract: (id: string, version: number, key: string) =>
    request<Extraction>('POST', '/api/v1/evidence/extraction', { sourceId: id, version }, key),
  retrospective: (id: string, reviewId: string, key: string) =>
    request<Retrospective>('POST', `/api/v1/decisions/${encodeURIComponent(id)}/retrospective`, { reviewId }, key),
  similar: (q: string, mode: 'postgres' | 'semantic') =>
    request<DecisionSearch>('GET', `/api/v1/search/decisions?q=${encodeURIComponent(q)}&mode=${mode}`),
  registry: (query: string) => request<RegistryItem[]>('GET', `/api/v1/decisions${query}`),
  decision: (id: string) => request<Decision>('GET', `/api/v1/decisions/${encodeURIComponent(id)}`),
  audit: (id: string) => request<AuditEvent[]>('GET', `/api/v1/decisions/${encodeURIComponent(id)}/audit`),
  calendar: (on: string) => request<CalendarItem[]>('GET', `/api/v1/calendar${on ? `?on=${on}` : ''}`),
  approve: (id: string, version: number, key: string) =>
    request<Decision>('POST', `/api/v1/decisions/${encodeURIComponent(id)}/approval`, { expectedVersion: version }, key),
  review: (id: string, batch: unknown, key: string) =>
    request<Review>('POST', `/api/v1/decisions/${encodeURIComponent(id)}/reviews`, batch, key),
  search: (q: string) => request<LessonMatch[]>('GET', `/api/v1/lessons/search?q=${encodeURIComponent(q)}`),
  publish: (id: string, reviewId: string, text: string, key: string) =>
    request<{ reviewId: string; text: string }>(
      'POST', `/api/v1/decisions/${encodeURIComponent(id)}/lessons`, { reviewId, text }, key),
};
