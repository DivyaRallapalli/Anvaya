import { boundedInteger, exactInteger, utcInstant } from './precision';

export interface ParticipantInput {
  name: string;
  contactEmail: string | null;
  contactPhone: string | null;
}
export interface Participant extends ParticipantInput {
  id: string;
  createdAt: string;
  updatedAt: string;
}
export interface ParticipantPage {
  items: Participant[];
  page: number;
  size: number;
  totalItems: string;
}

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw new Error('Invalid response');
  return value as Record<string, unknown>;
}

export function participant(value: unknown): Participant {
  const data = record(value);
  if (typeof data.id !== 'string' || typeof data.name !== 'string' ||
      (data.contactEmail !== null && typeof data.contactEmail !== 'string') ||
      (data.contactPhone !== null && typeof data.contactPhone !== 'string')) throw new Error('Invalid participant');
  boundedInteger(data.id);
  return { id: data.id, name: data.name, contactEmail: data.contactEmail, contactPhone: data.contactPhone,
    createdAt: utcInstant(data.createdAt), updatedAt: utcInstant(data.updatedAt) };
}

export function participantPage(value: unknown): ParticipantPage {
  const data = record(value);
  if (!Array.isArray(data.items) || typeof data.page !== 'number' || !Number.isInteger(data.page) || data.page < 0 ||
      typeof data.size !== 'number' || !Number.isInteger(data.size) || data.size < 1 || data.size > 100 ||
      data.items.length > data.size || typeof data.totalItems !== 'string') throw new Error('Invalid page');
  exactInteger(data.totalItems);
  return { items: data.items.map(participant), page: data.page, size: data.size, totalItems: data.totalItems };
}
