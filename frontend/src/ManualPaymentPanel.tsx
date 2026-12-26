import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import type { authClient } from './auth';
import type { ManualChannel, ManualPaymentCommand, ObligationDetail, Payment, PaymentPage } from './collections';
import { normalizedUpiReference, paymentChannelLabel } from './collections';
import { ApiError } from './api';
import { formatInr, istDate, istToday } from './precision';
import { Button, ErrorState, Field, Loading, Status } from './ui';

type Client = ReturnType<typeof authClient>;

function commandError(failure: unknown): string {
  if (failure instanceof ApiError) {
    switch (failure.problem?.code) {
      case 'ALREADY_PAID': return 'This obligation has already been paid. Review its payment history.';
      case 'OBLIGATION_CANCELLED': return 'This obligation has been cancelled.';
      case 'MANUAL_REQUEST_CONFLICT': return 'This confirmation identity was already used with different details. Review payment history.';
      case 'DUPLICATE_UPI_REFERENCE': return 'This UPI reference is already associated with an active payment.';
      case 'FULL_AMOUNT_REQUIRED': return 'The full obligation amount is required.';
      case 'INVALID_PAYMENT_FIELDS': case 'VALIDATION_FAILED': return 'Check the payment method, date and reference.';
      case 'CSRF_INVALID': return 'Your security token was refreshed. Retry the same confirmation.';
      case 'RATE_LIMIT_EXCEEDED': return 'Too many requests. Wait before retrying the same confirmation.';
    }
  }
  return 'The confirmation outcome is uncertain. Retry the same confirmation or review payment history before another action.';
}

function definitive(failure: unknown): boolean {
  return failure instanceof ApiError && failure.kind === 'http' && !!failure.problem &&
    ['ALREADY_PAID', 'OBLIGATION_CANCELLED', 'MANUAL_REQUEST_CONFLICT', 'DUPLICATE_UPI_REFERENCE',
      'FULL_AMOUNT_REQUIRED', 'INVALID_PAYMENT_FIELDS', 'VALIDATION_FAILED', 'RESOURCE_NOT_FOUND'].includes(failure.problem.code);
}

function PaymentDetails({ payment }: { payment: Payment }) {
  return <section aria-label="Payment details">
    <h4>Payment {payment.id}</h4>
    <p>{paymentChannelLabel(payment.channel)} · {payment.status} · {formatInr(payment.amountPaise)}</p>
    {payment.paymentDate && <p>Payment date (IST) {payment.paymentDate}</p>}
    {payment.externalUpiReference && <p>UPI reference {payment.externalUpiReference}</p>}
    {payment.simulatedReference && <p>Simulation reference {payment.simulatedReference}</p>}
    {payment.attemptId && <p>Attempt {payment.attemptId}</p>}
    {payment.recordedBy && <p>Recorded by collector {payment.recordedBy}</p>}
    <p>Recorded {payment.recordedAt}</p>
    {payment.reversal && <p>Reversed {payment.reversal.reversedAt} by collector {payment.reversal.reversedBy} · {payment.reversal.reason}</p>}
  </section>;
}

export function ManualPaymentPanel({ client, detail, collectorId, refresh }: {
  client: Client; detail: ObligationDetail; collectorId: string; refresh: (signal: AbortSignal) => Promise<void>;
}) {
  // Store only an interruption marker, scoped to this collector and obligation. UUID and receipt details stay in memory.
  const marker = `anvaya.manualPending.${collectorId}.${detail.id}`;
  const [interrupted, setInterrupted] = useState(() => {
    try { return sessionStorage.getItem(marker) === '1'; } catch { return false; }
  });
  const [history, setHistory] = useState<PaymentPage>();
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<Payment>();
  const [historyError, setHistoryError] = useState('');
  const [loading, setLoading] = useState(true);
  const [revision, setRevision] = useState(0);
  const [open, setOpen] = useState(false);
  const [channel, setChannel] = useState<ManualChannel>('MANUAL_CASH');
  const [date, setDate] = useState(istToday);
  const [reference, setReference] = useState('');
  const [verified, setVerified] = useState(false);
  const [command, setCommand] = useState<ManualPaymentCommand>();
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [refreshFailed, setRefreshFailed] = useState(false);
  const pending = useRef<AbortController | null>(null);
  const payable = detail.status === 'OUTSTANDING' || detail.status === 'OVERDUE';

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    const controller = new AbortController();
    client.listPayments(detail.id, page, controller.signal).then(data => {
      if (data.items.some(item => item.obligationId !== detail.id)) throw new Error("Unexpected history scope");
      if (!controller.signal.aborted) setHistory(data);
    }).catch(() => { if (!controller.signal.aborted) setHistoryError('Could not load payment history.'); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [client, detail.id, page, revision]);

  function mark(value: boolean) {
    try { if (value) sessionStorage.setItem(marker, '1'); else sessionStorage.removeItem(marker); } catch { /* History is always required before confirmation. */ }
    setInterrupted(value);
  }
  function reloadHistory(next = 0) {
    setLoading(true); setHistoryError(''); setSelected(undefined); setPage(next); setRevision(value => value + 1);
  }
  async function viewPayment(id: string) {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true); setHistoryError(''); setSelected(undefined);
    try {
      const receipt = await client.getPayment(detail.id, id, controller.signal);
      if (receipt.obligationId !== detail.id || receipt.id !== id) throw new Error("Unexpected payment scope");
      if (!controller.signal.aborted) setSelected(receipt);
    } catch { if (!controller.signal.aborted) setHistoryError('Could not load payment details. Retry View payment.'); }
    finally { pending.current = null; if (!controller.signal.aborted) setBusy(false); }
  }
  async function submit(event: FormEvent) {
    event.preventDefault();
    if (pending.current || !verified) return;
    let original = command;
    if (!original) {
      try {
        if (istDate(date) > istToday()) throw new Error();
        original = { manualRequestId: crypto.randomUUID(), channel, amountPaise: detail.amountPaise,
          paymentDate: date, externalUpiReference: channel === 'MANUAL_UPI' ? normalizedUpiReference(reference) : null };
      } catch { setError('Enter a valid payment date (today or earlier) and an optional UPI reference of at most 256 characters.'); return; }
      setCommand(original);
    }
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true); setError(''); setNotice(''); mark(true);
    try {
      const result = await client.confirmManualPayment(detail.id, original, controller.signal);
      if (controller.signal.aborted) return;
      if (result.obligationId !== detail.id || result.manualRequestId !== original.manualRequestId
          || result.channel !== original.channel || result.amountPaise !== original.amountPaise
          || result.paymentDate !== original.paymentDate || result.externalUpiReference !== original.externalUpiReference)
        throw new Error("Unexpected confirmation details");
      setNotice(result.replayed ? 'Original payment confirmation retrieved.' : 'Manual payment recorded.');
      mark(false); setCommand(undefined); setOpen(false); setVerified(false); reloadHistory();
      await refresh(controller.signal).catch(() => { if (!controller.signal.aborted) setRefreshFailed(true); });
    } catch (failure) {
      if (controller.signal.aborted) return;
      setError(commandError(failure));
      if (definitive(failure)) {
        mark(false); setCommand(undefined); setVerified(false); setOpen(false); reloadHistory();
        await refresh(controller.signal).catch(() => { if (!controller.signal.aborted) setRefreshFailed(true); });
      }
    } finally { pending.current = null; if (!controller.signal.aborted) setBusy(false); }
  }
  async function reconcile() {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true); setOpen(false); setCommand(undefined); setVerified(false); setError('');
    reloadHistory();
    try { await refresh(controller.signal); setRefreshFailed(false); }
    catch { if (!controller.signal.aborted) setRefreshFailed(true); }
    finally { pending.current = null; if (!controller.signal.aborted) setBusy(false); }
  }

  return <section className="manual-payment-panel" aria-label="Manual payment and history">
    <h3>Payment history</h3>
    {notice && <Status>{notice}</Status>}
    {historyError && <ErrorState>{historyError} <Button onClick={() => reloadHistory(page)}>Retry history</Button></ErrorState>}
    {loading ? <Loading>Loading payment history…</Loading> : history && <>
      {history.items.length === 0 && <p>No payment records.</p>}
      {history.items.map(receipt => <div className="obligation-row" key={receipt.id}>
        <div><strong>{paymentChannelLabel(receipt.channel)}</strong><p>{receipt.status} · {formatInr(receipt.amountPaise)}</p>
          <p>Recorded {receipt.recordedAt}</p></div>
        <Button disabled={busy} onClick={() => void viewPayment(receipt.id)}>View payment {receipt.id}</Button>
      </div>)}
      {BigInt(history.totalItems) > BigInt(history.size) && <nav className="participant-pagination" aria-label="Payment history pages">
        <Button disabled={busy || page === 0} onClick={() => reloadHistory(page - 1)}>Previous</Button>
        <span>Page {page + 1} · {history.totalItems} total</span>
        <Button disabled={busy || BigInt(page + 1) * BigInt(history.size) >= BigInt(history.totalItems)} onClick={() => reloadHistory(page + 1)}>Next</Button>
      </nav>}
    </>}
    {selected && <PaymentDetails payment={selected} />}
    {interrupted && !command && <ErrorState>A previous confirmation was interrupted. Review the current status and payment history, including any reversed records, and compare them with the external receipt before starting a new confirmation. The previous outcome may be uncertain.</ErrorState>}
    {error && <ErrorState>{error}</ErrorState>}
    {refreshFailed && <ErrorState>Could not refresh the obligation status. <Button disabled={busy} onClick={() => void reconcile()}>Refresh current status and history</Button></ErrorState>}
    {payable && !open && !loading && !historyError && !refreshFailed && history && <Button disabled={busy} onClick={() => { setOpen(true); setError(''); setVerified(false); }}>
      {interrupted ? 'Start new confirmation after review' : 'Record manual payment'}
    </Button>}
    {open && (payable || command) && <form onSubmit={submit}>
      <h3>Record manual payment</h3>
      <p>Full obligation amount <strong>{formatInr(detail.amountPaise)}</strong></p>
      <fieldset disabled={busy || !!command}>
        <legend>Payment method</legend>
        <label><input type="radio" name="payment-channel" checked={channel === 'MANUAL_CASH'} onChange={() => setChannel('MANUAL_CASH')} /> Cash</label>
        <label><input type="radio" name="payment-channel" checked={channel === 'MANUAL_UPI'} onChange={() => setChannel('MANUAL_UPI')} /> External UPI</label>
        <Field label="Payment date (IST)" type="date" required value={date} max={istToday()} onChange={event => setDate(event.target.value)} />
        {channel === 'MANUAL_UPI' && <Field label="UPI reference (optional)" value={reference} onChange={event => setReference(event.target.value)} />}
        <label><input type="checkbox" required checked={verified} onChange={event => setVerified(event.target.checked)} /> I independently verified receipt of this full payment and reviewed the payment history.</label>
      </fieldset>
      <p>Anvaya records your confirmation. UPI transfers are verified independently by the collector.</p>
      <Button type="submit" disabled={busy || !verified}>{busy ? 'Recording…' : command ? 'Retry same confirmation' : 'Confirm manual payment'}</Button>
      {command ? <Button disabled={busy} onClick={() => void reconcile()}>Review payment history</Button>
        : <Button disabled={busy} onClick={() => setOpen(false)}>Cancel</Button>}
    </form>}
  </section>;
}
