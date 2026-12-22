const maxBigint = 9223372036854775807n;
const decimal = /^(0|[1-9][0-9]*)$/u;

export function exactInteger(value: unknown): bigint {
  if (typeof value !== 'string' || !decimal.test(value) || /\s/u.test(value)) {
    throw new Error('Expected a canonical decimal string');
  }
  return BigInt(value);
}

export function boundedInteger(value: unknown, positive = true): bigint {
  const integer = exactInteger(value);
  if (integer > maxBigint || (positive && integer === 0n)) throw new Error('Value outside BIGINT range');
  return integer;
}

export function paiseToDecimal(value: string): string {
  const paise = exactInteger(value);
  return `${paise / 100n}.${(paise % 100n).toString().padStart(2, '0')}`;
}

export function decimalToPaise(value: string): string {
  if (!/^(0|[1-9][0-9]*)\.[0-9]{2}$/u.test(value) || /\s/u.test(value)) {
    throw new Error('Enter a canonical rupee amount with two decimal places');
  }
  const [rupees, fraction] = value.split('.');
  return (BigInt(rupees) * 100n + BigInt(fraction)).toString();
}

export function formatInr(value: string): string {
  const paise = exactInteger(value);
  const rupees = new Intl.NumberFormat('en-IN').format(paise / 100n);
  return `₹${rupees}.${(paise % 100n).toString().padStart(2, '0')}`;
}

export function canonicalUuid(value: unknown): string {
  if (typeof value !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/u.test(value) || value.length !== 36) {
    throw new Error('Expected canonical UUID');
  }
  return value;
}

export function istToday(now = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(now);
  const part = (type: string) => parts.find(item => item.type === type)?.value;
  return `${part('year')?.padStart(4, '0')}-${part('month')}-${part('day')}`;
}

export function istDate(value: unknown): string {
  if (typeof value !== 'string' || value.length !== 10 || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/u.test(value)) {
    throw new Error('Expected an IST calendar date');
  }
  const [year, month, day] = value.split('-').map(Number);
  const leap = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
  const days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  if (year === 0 || month < 1 || month > 12 || day < 1 || day > days[month - 1]) throw new Error('Invalid calendar date');
  return value;
}

export function utcInstant(value: unknown): string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?Z$/u.test(value) || !value.endsWith('Z')) {
    throw new Error('Expected UTC instant');
  }
  istDate(value.slice(0, 10));
  return value;
}

export function completionPercent(paid: string, expected: string): string | null {
  const total = exactInteger(expected);
  const numerator = exactInteger(paid);
  if (total === 0n) return null;
  if (numerator > total) throw new Error('Paid exceeds expected');
  const hundredths = (numerator * 20000n + total) / (2n * total);
  return paiseToDecimal(hundredths.toString());
}
