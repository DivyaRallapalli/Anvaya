import { boundedInteger, exactInteger, utcInstant } from './precision';

export interface Group {
  id: string;
  name: string;
  memberCount: string;
  createdAt: string;
  updatedAt: string;
}
export interface GroupPage {
  items: Group[];
  page: number;
  size: number;
  totalItems: string;
}

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error('Invalid response');
  return value as Record<string, unknown>;
}

export function group(value: unknown): Group {
  const data = record(value);
  if (typeof data.id !== 'string' || typeof data.name !== 'string' || typeof data.memberCount !== 'string')
    throw new Error('Invalid group');
  boundedInteger(data.id);
  exactInteger(data.memberCount);
  return { id: data.id, name: data.name, memberCount: data.memberCount,
    createdAt: utcInstant(data.createdAt), updatedAt: utcInstant(data.updatedAt) };
}

export function groupPage(value: unknown): GroupPage {
  const data = record(value);
  if (!Array.isArray(data.items) || typeof data.page !== 'number' || !Number.isInteger(data.page) || data.page < 0 ||
    typeof data.size !== 'number' || !Number.isInteger(data.size) || data.size < 1 || data.size > 100 ||
    data.items.length > data.size || typeof data.totalItems !== 'string') throw new Error('Invalid page');
  exactInteger(data.totalItems);
  return { items: data.items.map(group), page: data.page, size: data.size, totalItems: data.totalItems };
}

export function membership(value: unknown) {
  const data = record(value);
  if (typeof data.groupId !== 'string' || typeof data.participantId !== 'string') throw new Error('Invalid membership');
  boundedInteger(data.groupId);
  boundedInteger(data.participantId);
  return { groupId: data.groupId, participantId: data.participantId, joinedAt: utcInstant(data.joinedAt) };
}
