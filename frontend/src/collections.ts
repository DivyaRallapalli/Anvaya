import { boundedInteger, exactInteger, istDate, utcInstant } from './precision';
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
