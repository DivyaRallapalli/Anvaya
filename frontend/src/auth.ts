import { participant, participantPage } from './participants';
import type { ParticipantInput } from './participants';
import { ApiError, collectorClient } from './api';
import { boundedInteger } from './precision';

export interface Account { id: string; displayName: string; email: string }
interface CsrfBootstrap { token: string; headerName: 'X-CSRF-TOKEN' }

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error('Invalid response');
  return value as Record<string, unknown>;
}

function account(value: unknown): Account {
  const data = record(value);
  if (typeof data.id !== 'string' || typeof data.displayName !== 'string' || typeof data.email !== 'string') {
    throw new Error('Invalid account');
  }
  boundedInteger(data.id);
  return { id: data.id, displayName: data.displayName, email: data.email };
}

function csrfBootstrap(value: unknown): CsrfBootstrap {
  const data = record(value);
  if (typeof data.token !== 'string' || !data.token || data.headerName !== 'X-CSRF-TOKEN') throw new Error('Invalid CSRF response');
  return { token: data.token, headerName: data.headerName };
}

export function authClient(onSessionExpired: () => void) {
  let csrf: string | undefined;
  const request = collectorClient({ csrf: () => csrf, onSessionExpired: () => {
    csrf = undefined;
    onSessionExpired();
  } });
  async function refresh(signal?: AbortSignal) {
    csrf = undefined;
    const response = await request('/api/v1/auth/csrf', { decode: csrfBootstrap, signal });
    csrf = response.token;
  }
  return {
    me: (signal?: AbortSignal) => request('/api/v1/auth/me', { decode: account, signal }),
    refresh,
    listParticipants: (page: number, signal?: AbortSignal) =>
      request(`/api/v1/participants?page=${page}&size=25`, { decode: participantPage, signal }),
    getParticipant: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/participants/${id}`, { decode: participant, signal }),
    async saveParticipant(input: ParticipantInput, id?: string, signal?: AbortSignal) {
      if (!csrf) await refresh(signal);
      try {
        return await request(id ? `/api/v1/participants/${id}` : '/api/v1/participants',
          { method: id ? 'PUT' : 'POST', body: input, decode: participant, signal });
      } catch (failure) {
        if (failure instanceof ApiError && failure.problem?.code === 'CSRF_INVALID') await refresh(signal);
        throw failure;
      }
    },
    clear: () => { csrf = undefined; },
    async register(input: { displayName: string; email: string; password: string }) {
      if (!csrf) await refresh();
      return request('/api/v1/auth/register', { method: 'POST', body: input, decode: account });
    },
    async signIn(input: { email: string; password: string }) {
      if (!csrf) await refresh();
      try { return await request('/api/v1/auth/sign-in', { method: 'POST', body: input, decode: account }); }
      finally { csrf = undefined; }
    },
    async signOut() {
      if (!csrf) await refresh();
      try {
        await request('/api/v1/auth/sign-out', { method: 'POST', decode: value => {
          if (value !== undefined) throw new Error('Expected an empty response');
        } });
      } finally { csrf = undefined; }
    },
  };
}
