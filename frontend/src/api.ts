import { canonicalUuid } from './precision';

export interface ValidationIssue { field: string; code: string; message: string }
export interface Problem {
  status: number;
  code: string;
  requestId: string;
  errors: ValidationIssue[];
}

export class ApiError extends Error {
  constructor(readonly kind: 'http' | 'network' | 'response', readonly problem?: Problem) {
    super(kind === 'network' ? 'Could not connect. Check your connection.' : 'The request could not be completed.');
  }
}

function object(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export function parseProblem(value: unknown, status: number, requestId: string): Problem {
  const fallback = { status, code: 'UNEXPECTED_RESPONSE', requestId, errors: [] };
  try { canonicalUuid(requestId); } catch { return fallback; }
  if (!object(value) || value.status !== status || typeof value.code !== 'string' ||
      !/^[A-Z][A-Z0-9_]*$/u.test(value.code) || value.requestId !== requestId || typeof value.title !== 'string' || typeof value.type !== 'string') return fallback;
  const errors = Array.isArray(value.errors) ? value.errors.filter((issue): issue is ValidationIssue =>
    object(issue) && typeof issue.field === 'string' && typeof issue.code === 'string' &&
    typeof issue.message === 'string') : [];
  return { status, code: value.code, requestId, errors };
}

interface CollectorOptions {
  csrf?: () => string | undefined;
  onSessionExpired?: () => void;
}

interface RequestOptions<T> {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  body?: unknown;
  signal?: AbortSignal;
  decode: (value: unknown) => T;
}

export function collectorClient(options: CollectorOptions = {}) {
  return async function request<T>(path: `/api/v1/${string}`, settings: RequestOptions<T>): Promise<T> {
    const pathname = new URL(path, window.location.origin).pathname;
    if (!path.startsWith('/api/v1/') || /[\\#]/u.test(path) ||
        !pathname.startsWith('/api/v1/') || pathname.includes('%') ||
        pathname.startsWith('/api/v1/guest')) throw new Error('Invalid collector API path');
    const method = settings.method ?? 'GET';
    const headers = new Headers({ Accept: 'application/json, application/problem+json' });
    if (settings.body !== undefined) headers.set('Content-Type', 'application/json');
    if (method !== 'GET') {
      const csrf = options.csrf?.();
      if (csrf) headers.set('X-CSRF-TOKEN', csrf);
    }
    const body = settings.body === undefined ? undefined : JSON.stringify(settings.body);
    let response: Response;
    try {
      response = await fetch(path, { method, headers, credentials: 'same-origin', cache: 'no-store',
        redirect: 'error', signal: settings.signal, body });
    } catch (failure) {
      if (settings.signal?.aborted) throw failure;
      throw new ApiError('network');
    }
    if (!response.ok) {
      const value: unknown = response.headers.get('Content-Type')?.startsWith('application/problem+json')
        ? await response.json().catch(() => undefined) : undefined;
      settings.signal?.throwIfAborted();
      const problem = parseProblem(value, response.status, response.headers.get('X-Request-ID') ?? '');
      if (problem.status === 401 && problem.code === 'AUTHENTICATION_REQUIRED') options.onSessionExpired?.();
      throw new ApiError('http', problem);
    }
    try {
      if (response.status !== 204 && !response.headers.get('Content-Type')?.startsWith('application/json')) {
        throw new Error('Unsupported response type');
      }
      return settings.decode(response.status === 204 ? undefined : await response.json());
    } catch (failure) {
      if (settings.signal?.aborted) throw failure;
      throw new ApiError('response');
    }
  };
}
