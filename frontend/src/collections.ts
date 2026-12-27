import { boundedInteger, canonicalUuid, exactInteger, istDate, utcInstant } from './precision';
import type { ValidationIssue } from './api';

export interface Terms { title: string; amountPaise: string; dueDate: string }
export interface Draft extends Terms {
  id: string; groupId: string; draftVersion: string; selectedParticipantCount: number;
  projectedExpectedPaise: string; createdAt: string; updatedAt: string;
}
export interface ActivationResult {
  collectionId: string; status: 'ACTIVATED'; draftVersion: string; issuedObligationCount: number;
  activatedAt: string; replayed: boolean;
}
export interface DraftPage { items: Draft[]; page: number; size: number; totalItems: string }
export interface SelectedParticipant { id: string; name: string; currentGroupMember: boolean }
export interface Preview extends Terms {
  collectionId: string; draftVersion: string; participants: SelectedParticipant[];
  participantCount: number; projectedExpectedPaise: string; canActivate: boolean; validationIssues: ValidationIssue[];
}

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || !value || Array.isArray(value)) throw new Error('Invalid response');
  return value as Record<string, unknown>;
}
function string(value: unknown): string {
  if (typeof value !== 'string') throw new Error('Invalid text');
  return value;
}
function integer(value: unknown, positive = true): string {
  boundedInteger(value, positive);
  return string(value);
}
function aggregate(value: unknown): string {
  exactInteger(value);
  return string(value);
}
function count(value: unknown, max = 500): number {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < 0 || value > max) throw new Error('Invalid count');
  return value;
}
function terms(data: Record<string, unknown>): Terms {
  if (data.currency !== 'INR') throw new Error('Invalid currency');
  return { title: string(data.title), amountPaise: integer(data.amountPaise), dueDate: istDate(data.dueDate) };
}
export function draft(value: unknown): Draft {
  const data = record(value);
  if (data.status !== 'DRAFT' || data.activatedAt !== null || data.totals !== null) throw new Error('Invalid draft');
  return { ...terms(data), id: integer(data.id), groupId: integer(data.groupId), draftVersion: integer(data.draftVersion, false),
    selectedParticipantCount: count(data.selectedParticipantCount), projectedExpectedPaise: aggregate(data.projectedExpectedPaise),
    createdAt: utcInstant(data.createdAt), updatedAt: utcInstant(data.updatedAt) };
}
export function draftPage(value: unknown): DraftPage {
  const data = record(value);
  if (!Array.isArray(data.items)) throw new Error('Invalid page');
  const size = count(data.size, 100);
  if (size === 0 || data.items.length > size) throw new Error('Invalid page');
  return { items: data.items.map(draft), page: count(data.page, 2147483647), size, totalItems: aggregate(data.totalItems) };
}
export function preview(value: unknown): Preview {
  const data = record(value);
  if (!Array.isArray(data.participants) || !Array.isArray(data.validationIssues) || typeof data.canActivate !== 'boolean')
    throw new Error('Invalid preview');
  const participants = data.participants.map(value => {
    const item = record(value);
    if (typeof item.currentGroupMember !== 'boolean') throw new Error('Invalid eligibility');
    return { id: integer(item.id), name: string(item.name), currentGroupMember: item.currentGroupMember };
  });
  const participantCount = count(data.participantCount);
  if (participants.length !== participantCount) throw new Error('Invalid selection count');
  return { ...terms(data), collectionId: integer(data.collectionId), draftVersion: integer(data.draftVersion, false),
    participants, participantCount, projectedExpectedPaise: aggregate(data.projectedExpectedPaise), canActivate: data.canActivate,
    validationIssues: data.validationIssues.map(value => {
      const issue = record(value);
      return { field: string(issue.field), code: string(issue.code), message: string(issue.message) };
    }) };
}

export function activationResult(value: unknown): ActivationResult {
  const data = record(value);
  const issuedObligationCount = count(data.issuedObligationCount);
  if (data.status !== 'ACTIVATED' || issuedObligationCount === 0 || typeof data.replayed !== 'boolean')
    throw new Error('Invalid activation result');
  return { collectionId: integer(data.collectionId), status: data.status, draftVersion: integer(data.draftVersion, false),
    issuedObligationCount, activatedAt: utcInstant(data.activatedAt), replayed: data.replayed };
}

// Only the reviewed command identity is retained for explicit same-tab recovery after a reload.
// It carries no credentials, names, amounts or payment-link data.
const activationRecoveryKey = 'anvaya.activationRecovery';
export interface ReviewedActivation { collectionId: string; draftVersion: string }
export function readActivationRecovery(collectorId: string): ReviewedActivation | undefined {
  try {
    const raw = sessionStorage.getItem(activationRecoveryKey);
    if (!raw) return undefined;
    const data = record(JSON.parse(raw));
    if (data.collectorId !== collectorId) return undefined;
    return { collectionId: integer(data.collectionId), draftVersion: integer(data.draftVersion, false) };
  } catch { return undefined; }
}
export function rememberActivation(collectorId: string, command: ReviewedActivation) {
  try {
    sessionStorage.setItem(activationRecoveryKey, JSON.stringify({ collectorId,
      collectionId: command.collectionId, draftVersion: command.draftVersion }));
  } catch { /* In-place replay remains available if browser storage is disabled. */ }
}
export function clearActivationRecovery() {
  try { sessionStorage.removeItem(activationRecoveryKey); } catch { /* Storage may be disabled. */ }
}

export interface Totals {
  expectedPaise: string; collectedPaise: string; outstandingPaise: string; overduePaise: string;
  cancelledPaise: string; completionPercentDisplay: string | null;
}
export interface Activated extends Omit<Draft, 'projectedExpectedPaise'> {
  status: 'ACTIVATED'; activatedAt: string; totals: Totals;
}
export type Collection = (Draft & { status: 'DRAFT' }) | Activated;
export interface CollectionPage { items: Collection[]; page: number; size: number; totalItems: string }
export type ObligationStatus = 'PAID' | 'OUTSTANDING' | 'OVERDUE' | 'CANCELLED';
export interface Cancellation { cancelledAt: string; cancelledBy: string; reason: string }
export interface Obligation {
  id: string; collectionId: string; participantId: string; participantNameAtIssue: string;
  amountPaise: string; dueDate: string; issuedAt: string; status: ObligationStatus; cancellation: Cancellation | null;
}
export interface ObligationPage { items: Obligation[]; page: number; size: number; totalItems: string }
export interface ObligationDetail extends Obligation {
  activePayment: Payment | null;
  latestAttempt: Attempt | null;
}
export interface Attempt {
  id: string; obligationId: string; status: 'PENDING' | 'SUCCEEDED' | 'FAILED';
  attemptNumber: number; initiatedAt: string; deadlineAt: string; resolvedAt: string | null;
  failureReason: string | null; acceptedPaymentId: string | null;
}
export interface AttemptPage { items: Attempt[]; page: number; size: number; totalItems: string }
export interface Reconciliation { collectionId: string; businessDate: string; asOf: string; totals: Totals;
  obligationCounts: Record<Lowercase<ObligationStatus>, number> }
function totals(value: unknown): Totals {
  const data = record(value);
  const completion = data.completionPercentDisplay;
  if (completion !== null && (typeof completion !== 'string' || !/^(?:[0-9]|[1-9][0-9])\.[0-9]{2}$|^100\.00$/u.test(completion))) throw new Error('Invalid completion');
  return { expectedPaise: aggregate(data.expectedPaise), collectedPaise: aggregate(data.collectedPaise),
    outstandingPaise: aggregate(data.outstandingPaise), overduePaise: aggregate(data.overduePaise),
    cancelledPaise: aggregate(data.cancelledPaise), completionPercentDisplay: completion };
}
export function collection(value: unknown): Collection {
  const data = record(value);
  if (data.status === 'DRAFT') return { ...draft(value), status: 'DRAFT' };
  if (data.status !== 'ACTIVATED' || data.projectedExpectedPaise !== null) throw new Error('Invalid collection');
  return { ...terms(data), status: 'ACTIVATED', id: integer(data.id), groupId: integer(data.groupId),
    draftVersion: integer(data.draftVersion, false), selectedParticipantCount: count(data.selectedParticipantCount),
    createdAt: utcInstant(data.createdAt), updatedAt: utcInstant(data.updatedAt), activatedAt: utcInstant(data.activatedAt),
    totals: totals(data.totals) };
}
function pageOf<T>(value: unknown, decode: (value: unknown) => T) {
  const data = record(value);
  const size = count(data.size, 100);
  if (!Array.isArray(data.items) || size === 0 || data.items.length > size) throw new Error('Invalid page');
  return { items: data.items.map(decode), page: count(data.page, 2147483647), size, totalItems: aggregate(data.totalItems) };
}
export const collectionPage = (value: unknown): CollectionPage => pageOf(value, collection);
export function obligation(value: unknown): Obligation {
  const data = record(value);
  const status = data.status;
  if (status !== 'PAID' && status !== 'OUTSTANDING' && status !== 'OVERDUE' && status !== 'CANCELLED') throw new Error('Invalid status');
  if (data.currency !== 'INR') throw new Error('Invalid currency');
  const cancelled = data.cancellation === null ? null : record(data.cancellation);
  if ((status === 'CANCELLED') !== (cancelled !== null)) throw new Error('Invalid cancellation');
  return { id: integer(data.id), collectionId: integer(data.collectionId), participantId: integer(data.participantId),
    participantNameAtIssue: string(data.participantNameAtIssue), amountPaise: integer(data.amountPaise), dueDate: istDate(data.dueDate),
    issuedAt: utcInstant(data.issuedAt), status, cancellation: cancelled && { cancelledAt: utcInstant(cancelled.cancelledAt),
      cancelledBy: integer(cancelled.cancelledBy), reason: string(cancelled.reason) } };
}
export const obligationPage = (value: unknown): ObligationPage => pageOf(value, obligation);
const nullableString = (value: unknown) => value === null ? null : string(value);
export function attempt(value: unknown): Attempt {
  const data = record(value);
  const status = data.status;
  if (status !== 'PENDING' && status !== 'SUCCEEDED' && status !== 'FAILED') throw new Error('Invalid attempt status');
  const number = count(data.attemptNumber, 2147483647);
  if (number === 0) throw new Error('Invalid attempt number');
  return { id: integer(data.id), obligationId: integer(data.obligationId), status, attemptNumber: number,
    initiatedAt: utcInstant(data.initiatedAt), deadlineAt: utcInstant(data.deadlineAt),
    resolvedAt: data.resolvedAt === null ? null : utcInstant(data.resolvedAt),
    failureReason: nullableString(data.failureReason), acceptedPaymentId: data.acceptedPaymentId === null ? null : integer(data.acceptedPaymentId) };
}
export const attemptPage = (value: unknown): AttemptPage => pageOf(value, attempt);
export function deliveryPage(value: unknown) {
  return pageOf(value, item => {
    const data = record(item);
    const classification = string(data.classification), disposition = string(data.disposition), outcome = string(data.receivedOutcome);
    if (!['FIRST', 'DUPLICATE', 'CONFLICTING', 'LATE'].includes(classification) ||
      !['ACCEPTED_SUCCESS', 'ACCEPTED_FAILURE', 'REJECTED_PAID', 'REJECTED_CANCELLED', 'TIMED_OUT', 'PRESERVED_TERMINAL'].includes(disposition) ||
      !['SUCCESS', 'FAILURE'].includes(outcome)) throw new Error('Invalid delivery');
    return { id: integer(data.id), attemptId: integer(data.attemptId), resultId: string(data.resultId), receivedOutcome: outcome,
      classification, disposition, reasonCode: nullableString(data.reasonCode), receivedAt: utcInstant(data.receivedAt), processedAt: utcInstant(data.processedAt) };
  });
}
export type DeliveryPage = ReturnType<typeof deliveryPage>;
export function obligationDetail(value: unknown): ObligationDetail {
  const data = record(value);
  return { ...obligation(value), activePayment: data.activePayment === null ? null : payment(data.activePayment),
    latestAttempt: data.latestAttempt === null ? null : attempt(data.latestAttempt) };
}
export function reconciliation(value: unknown): Reconciliation {
  const data = record(value);
  const counts = record(data.obligationCounts);
  if (data.currency !== 'INR') throw new Error('Invalid currency');
  return { collectionId: integer(data.collectionId), businessDate: istDate(data.businessDate), asOf: utcInstant(data.asOf),
    totals: totals(data.totals), obligationCounts: { paid: count(counts.paid), overdue: count(counts.overdue),
      outstanding: count(counts.outstanding), cancelled: count(counts.cancelled) } };
}

export type ManualChannel = 'MANUAL_CASH' | 'MANUAL_UPI';
export interface ManualPaymentCommand {
  manualRequestId: string; channel: ManualChannel; amountPaise: string; paymentDate: string;
  externalUpiReference: string | null;
}
export interface Payment {
  id: string; obligationId: string; channel: ManualChannel | 'SIMULATED'; amountPaise: string;
  attemptId: string | null; simulatedReference: string | null; manualRequestId: string | null;
  paymentDate: string | null; externalUpiReference: string | null; recordedBy: string | null; recordedAt: string;
  status: 'ACTIVE' | 'REVERSED'; reversal: { reversedBy: string; reversedAt: string; reason: string } | null;
}
export interface PaymentPage { items: Payment[]; page: number; size: number; totalItems: string }
export interface ManualPaymentResult extends Payment { replayed: boolean }

export function payment(value: unknown): Payment {
  const data = record(value);
  const { channel, status } = data;
  if (data.currency !== 'INR' || (channel !== 'MANUAL_CASH' && channel !== 'MANUAL_UPI' && channel !== 'SIMULATED')
      || (status !== 'ACTIVE' && status !== 'REVERSED')) throw new Error('Invalid payment');
  const reversal = data.reversal === null ? null : record(data.reversal);
  if ((status === 'REVERSED') !== (reversal !== null)) throw new Error('Invalid reversal');
  return { id: integer(data.id), obligationId: integer(data.obligationId), channel, status, amountPaise: integer(data.amountPaise),
    attemptId: data.attemptId === null ? null : integer(data.attemptId),
    simulatedReference: data.simulatedReference === null ? null : canonicalUuid(data.simulatedReference),
    manualRequestId: data.manualRequestId === null ? null : canonicalUuid(data.manualRequestId),
    paymentDate: data.paymentDate === null ? null : istDate(data.paymentDate), externalUpiReference: nullableString(data.externalUpiReference),
    recordedBy: data.recordedBy === null ? null : integer(data.recordedBy), recordedAt: utcInstant(data.recordedAt),
    reversal: reversal && { reversedBy: integer(reversal.reversedBy), reversedAt: utcInstant(reversal.reversedAt), reason: string(reversal.reason) } };
}
export const paymentPage = (value: unknown): PaymentPage => pageOf(value, payment);
export function manualPaymentResult(value: unknown): ManualPaymentResult {
  const data = record(value);
  const receipt = payment(value);
  if (typeof data.replayed !== 'boolean' || receipt.channel === 'SIMULATED') throw new Error('Invalid confirmation');
  return { ...receipt, replayed: data.replayed };
}
export function paymentChannelLabel(channel: Payment['channel']): string {
  return { MANUAL_CASH: 'Manual cash', MANUAL_UPI: 'Manual external UPI', SIMULATED: 'Simulated online' }[channel];
}
export function normalizedUpiReference(value: string): string | null {
  // eslint-disable-next-line no-control-regex -- exact Unicode White_Space includes control characters.
  const trimmed = value.replace(/^[\u0009-\u000d\u0020\u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000]+|[\u0009-\u000d\u0020\u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000]+$/gu, '');
  // eslint-disable-next-line no-control-regex -- PostgreSQL text cannot contain NUL.
  if ([...trimmed].length > 256 || /[\u0000\ud800-\udfff]/u.test(trimmed)) throw new Error('Invalid UPI reference');
  return trimmed || null;
}
