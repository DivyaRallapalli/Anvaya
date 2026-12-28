import { paymentLink, reminder } from './paymentLinks';
import { activationResult, draft, collection, collectionPage, preview, obligationPage, obligation, obligationDetail, reconciliation, payment, paymentPage, manualPaymentResult, attemptPage, deliveryPage } from './collections';
import type { Terms, ManualPaymentCommand } from './collections';
import { group, groupPage, membership } from './groups';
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
  async function rosterWrite<T>(path: `/api/v1/${string}`, method: 'POST' | 'PUT' | 'DELETE',
    decode: (value: unknown) => T, signal?: AbortSignal, body?: unknown) {
    if (!csrf) await refresh(signal);
    try {
      return await request(path, { method, decode, signal, body });
    } catch (failure) {
      if (failure instanceof ApiError && failure.problem?.code === 'CSRF_INVALID') await refresh(signal);
      throw failure;
    }
  }
  return {
    listCollections: (page: number, signal?: AbortSignal) =>
      request(`/api/v1/collections?page=${page}&size=25`, { decode: collectionPage, signal }),
    getCollection: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/collections/${id}`, { decode: collection, signal }),
    getReconciliation: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/collections/${id}/reconciliation`, { decode: reconciliation, signal }),
    listObligations: (id: string, page: number, status: string, signal?: AbortSignal) =>
      request(`/api/v1/collections/${id}/obligations?page=${page}&size=25${status ? `&status=${status}` : ""}`, { decode: obligationPage, signal }),
    prepareReminder: (id: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/reminder/prepare`, 'POST', reminder, signal),
    authorizeReminderCopy: (id: string, reviewedLinkId: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/reminder/authorize-copy`, 'POST', reminder, signal, { reviewedLinkId }),
    getPaymentLink: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}/payment-link`, { decode: paymentLink, signal }),
    revokePaymentLink: (id: string, linkId: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/payment-links/${linkId}/revoke`, 'POST', paymentLink, signal),
    regeneratePaymentLink: (id: string, linkId: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/payment-links/${linkId}/regenerate`, 'POST', paymentLink, signal),
    getObligation: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}`, { decode: obligationDetail, signal }),
    listAttempts: (id: string, page: number, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}/attempts?page=${page}&size=25`, { decode: attemptPage, signal }),
    listDeliveries: (id: string, attemptId: string, page: number, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}/attempts/${attemptId}/deliveries?page=${page}&size=25`, { decode: deliveryPage, signal }),
    listPayments: (id: string, page: number, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}/payments?page=${page}&size=25`, { decode: paymentPage, signal }),
    getPayment: (id: string, paymentId: string, signal?: AbortSignal) =>
      request(`/api/v1/obligations/${id}/payments/${paymentId}`, { decode: payment, signal }),
    reverseManualPayment: (id: string, paymentId: string, reason: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/payments/${paymentId}/reverse`, 'POST', payment, signal, { reason }),
    cancelObligation: (id: string, reason: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/cancel`, 'POST', obligation, signal, { reason }),
    confirmManualPayment: (id: string, command: ManualPaymentCommand, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/obligations/${id}/manual-payments`, 'POST', manualPaymentResult, signal, command),
    previewCollection: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/collections/${id}/preview`, { decode: preview, signal }),
    createCollection: (input: Terms & { groupId: string; participantIds?: string[] }, signal?: AbortSignal) =>
      rosterWrite('/api/v1/collections', 'POST', draft, signal, input),
    editDraft: (id: string, input: Terms & { expectedDraftVersion: string; participantIds: string[] }, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/collections/${id}/draft`, 'PUT', draft, signal, input),
    activateCollection: (id: string, reviewedDraftVersion: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/collections/${id}/activate`, 'POST', activationResult, signal, { reviewedDraftVersion }),
    listGroups: (page: number, signal?: AbortSignal) =>
      request(`/api/v1/groups?page=${page}&size=25`, { decode: groupPage, signal }),
    getGroup: (id: string, signal?: AbortSignal) =>
      request(`/api/v1/groups/${id}`, { decode: group, signal }),
    listMembers: (id: string, page: number, signal?: AbortSignal) =>
      request(`/api/v1/groups/${id}/members?page=${page}&size=25`, { decode: participantPage, signal }),
    createGroup: (name: string, signal?: AbortSignal) =>
      rosterWrite('/api/v1/groups', 'POST', group, signal, { name }),
    addMember: (id: string, participant: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/groups/${id}/members/${participant}`, 'PUT', membership, signal),
    removeMember: (id: string, participant: string, signal?: AbortSignal) =>
      rosterWrite(`/api/v1/groups/${id}/members/${participant}`, 'DELETE', value => {
        if (value !== undefined) throw new Error('Expected an empty response');
      }, signal),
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
