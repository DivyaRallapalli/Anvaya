import { ApiError, parseProblem } from './api';
import { boundedInteger, istDate, utcInstant } from './precision';

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error('Invalid response');
  return value as Record<string, unknown>;
}

function string(value: unknown): string {
  if (typeof value !== 'string' || !value) throw new Error('Invalid response');
  return value;
}

function id(value: unknown): string {
  boundedInteger(value);
  return string(value);
}

export interface PaymentLink {
  id: string;
  obligationId: string;
  status: 'VALID' | 'REVOKED';
  previousLinkId: string | null;
  issuedAt: string;
  revokedAt: string | null;
  shareUrl: string | null;
}

export function paymentLink(value: unknown): PaymentLink {
  const data = record(value);
  if (data.status !== 'VALID' && data.status !== 'REVOKED') throw new Error('Invalid link status');
  const shareUrl = data.shareUrl === null ? null : string(data.shareUrl);
  const revokedAt = data.revokedAt === null ? null : utcInstant(data.revokedAt);
  if (data.status === 'VALID') {
    if (shareUrl === null || revokedAt !== null) throw new Error('Invalid link');
    const url = new URL(shareUrl);
    if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password || url.search ||
      url.pathname !== '/pay' || !/^#[A-Za-z0-9_-]{43}$/u.test(url.hash)) throw new Error('Invalid share URL');
  } else if (shareUrl !== null || revokedAt === null) throw new Error('Invalid revoked link');
  return { id: id(data.id), obligationId: id(data.obligationId), status: data.status,
    previousLinkId: data.previousLinkId === null ? null : id(data.previousLinkId),
    issuedAt: utcInstant(data.issuedAt), revokedAt, shareUrl };
}

export interface Reminder {
  obligationId: string;
  linkId: string;
  message: string;
  validatedAt: string;
}

export function reminder(value: unknown): Reminder {
  const data = record(value);
  return { obligationId: id(data.obligationId), linkId: id(data.linkId),
    message: string(data.message), validatedAt: utcInstant(data.validatedAt) };
}

interface GuestAttempt {
  attemptNumber: number;
  status: string;
  initiatedAt: string;
  deadlineAt: string;
  resolvedAt: string | null;
  failureReason: string | null;
}

export interface GuestRequest {
  collectorDisplayName: string;
  participantLabel: string;
  collectionTitle: string;
  amountPaise: string;
  dueDate: string;
  obligationStatus: string;
  latestAttempt: GuestAttempt | null;
  canStartNewAttempt: boolean;
  pollAfterSeconds: number | null;
}

function guestRequest(value: unknown): GuestRequest {
  const data = record(value);
  const status = string(data.obligationStatus);
  boundedInteger(data.amountPaise);
  if (data.currency !== 'INR' || !['OUTSTANDING', 'OVERDUE', 'PAID', 'CANCELLED'].includes(status)
    || typeof data.canStartNewAttempt !== 'boolean') throw new Error('Invalid guest request');
  let latestAttempt: GuestAttempt | null = null;
  if (data.latestAttempt !== null) {
    const attempt = record(data.latestAttempt);
    if (typeof attempt.attemptNumber !== 'number' || !Number.isInteger(attempt.attemptNumber)
      || attempt.attemptNumber < 1 || attempt.attemptNumber > 2147483647
      || !['PENDING', 'FAILED', 'SUCCEEDED'].includes(string(attempt.status))) throw new Error('Invalid attempt');
    latestAttempt = { attemptNumber: attempt.attemptNumber, status: string(attempt.status),
      initiatedAt: utcInstant(attempt.initiatedAt), deadlineAt: utcInstant(attempt.deadlineAt),
      resolvedAt: attempt.resolvedAt === null ? null : utcInstant(attempt.resolvedAt),
      failureReason: attempt.failureReason === null ? null : string(attempt.failureReason) };
  }
  const pollAfterSeconds = data.pollAfterSeconds;
  if (pollAfterSeconds !== null && (typeof pollAfterSeconds !== 'number' ||
      !Number.isSafeInteger(pollAfterSeconds) || pollAfterSeconds < 1 || pollAfterSeconds > 2147483647)) throw new Error('Invalid polling hint');
  return { canStartNewAttempt: data.canStartNewAttempt, pollAfterSeconds, collectorDisplayName: string(data.collectorDisplayName), participantLabel: string(data.participantLabel),
    collectionTitle: string(data.collectionTitle), amountPaise: string(data.amountPaise), dueDate: istDate(data.dueDate),
    obligationStatus: status, latestAttempt };
}

export async function fetchGuestRequest(token: string, signal: AbortSignal): Promise<GuestRequest> {
  let response: Response;
  try {
    response = await fetch('/api/v1/guest/payment-request', {
      credentials: 'omit', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', signal,
      headers: { Authorization: `PaymentLink ${token}`, Accept: 'application/json, application/problem+json' },
    });
  } catch (failure) {
    if (signal.aborted) throw failure;
    throw new ApiError('network');
  }
  if (!response.ok) {
    const data: unknown = await response.json().catch(() => undefined);
    throw new ApiError('http', parseProblem(data, response.status, response.headers.get('X-Request-ID') ?? ''));
  }
  try {
    if (!response.headers.get('Content-Type')?.startsWith('application/json')) throw new Error('Invalid response');
    return guestRequest(await response.json());
  } catch {
    throw new ApiError('response');
  }
}

/** The next authoritative GET reconciles both accepted and ambiguous command responses. */
export async function initiateGuestAttempt(token: string, expectedLatestAttemptNumber: number | null, signal: AbortSignal) {
  const response = await fetch('/api/v1/guest/payment-request/attempts', {
    method: 'POST', credentials: 'omit', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', signal,
    headers: { Authorization: `PaymentLink ${token}`, 'Content-Type': 'application/json', Accept: 'application/json, application/problem+json' },
    body: JSON.stringify({ expectedLatestAttemptNumber }),
  });
  if (!response.ok) {
    const data: unknown = await response.json().catch(() => undefined);
    throw new ApiError('http', parseProblem(data, response.status, response.headers.get('X-Request-ID') ?? ''));
  }
}
