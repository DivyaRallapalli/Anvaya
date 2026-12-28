import { useEffect, useRef, useState } from 'react';
import type { authClient } from './auth';
import type { Reminder } from './paymentLinks';
import { ApiError } from './api';
import { Button, ErrorState, Loading, Status } from './ui';

export function ReminderPanel({ client, obligationId }: {
  client: ReturnType<typeof authClient>; obligationId: string;
}) {
  const [review, setReview] = useState<Reminder>();
  const [fallback, setFallback] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const active = useRef<AbortController | null>(null);

  useEffect(() => {
    function clear() {
      active.current?.abort();
      setReview(undefined); setFallback(false); setNotice(''); setBusy(false);
    }
    function hidden() { if (document.visibilityState === 'hidden') clear(); }
    document.addEventListener('visibilitychange', hidden);
    window.addEventListener('pagehide', clear);
    return () => {
      active.current?.abort();
      document.removeEventListener('visibilitychange', hidden);
      window.removeEventListener('pagehide', clear);
    };
  }, []);

  async function run(copy: boolean) {
    if (copy && !review) return;
    active.current?.abort();
    const controller = new AbortController();
    active.current = controller;
    const signal = controller.signal;
    setBusy(true); setFallback(false); setError(''); setNotice('');
    setReview(undefined);
    try {
      const result = copy && review
        ? await client.authorizeReminderCopy(obligationId, review.linkId, signal)
        : await client.prepareReminder(obligationId, signal);
      signal.throwIfAborted();
      if (result.obligationId !== obligationId || (copy && result.linkId !== review?.linkId))
        throw new Error('Unexpected reminder');
      setReview(result);
      if (copy) {
        try {
          if (!navigator.clipboard) throw new Error('Clipboard unavailable');
          await navigator.clipboard.writeText(result.message);
          if (!signal.aborted) setNotice('Reminder copied. Share it manually through your preferred channel.');
        } catch {
          if (!signal.aborted && document.visibilityState === 'visible') setFallback(true);
        }
      }
    } catch (failure) {
      if (signal.aborted) return;
      const code = failure instanceof ApiError ? failure.problem?.code : undefined;
      setError(code === 'OBLIGATION_NOT_PAYABLE' ? 'This obligation is no longer eligible. Refresh financial details.'
        : code === 'STALE_PAYMENT_LINK' ? 'The payment link changed. Prepare and review a new reminder.'
        : code === 'PAYMENT_LINK_NOT_VALID' ? 'A valid payment link is required. Check link management and prepare again.'
        : code === 'LINK_CREDENTIAL_UNAVAILABLE' ? 'The payment link credential is unavailable. Try preparing again later.'
        : code === 'RATE_LIMIT_EXCEEDED' ? 'Too many requests. Wait before preparing again.'
        : 'The reminder could not be checked. Prepare and review it again.');
    } finally {
      if (!signal.aborted) setBusy(false);
    }
  }

  return <section aria-label="Individual reminder">
    <h3>Individual reminder</h3>
    <Button disabled={busy} onClick={() => void run(false)}>{review ? 'Prepare again' : 'Prepare reminder'}</Button>
    {busy && <Loading>Checking reminder eligibility…</Loading>}
    {error && <ErrorState>{error}</ErrorState>}
    {notice && <Status>{notice}</Status>}
    {review && <>
      <p>Review the current reminder before copying.</p>
      {fallback ? <>
        <p>Clipboard copying could not be confirmed. Select the text and copy it manually, or try Copy reminder again.</p>
        <label htmlFor="reminder-text">Validated reminder text</label>
        <textarea id="reminder-text" readOnly value={review.message} rows={6}
          onFocus={event => event.target.select()} autoComplete="off" spellCheck={false} />
      </> : <p className="reminder-preview">{review.message}</p>}
      <p>Checked at {review.validatedAt}. Payment or link status may change after copying.</p>
      <Button disabled={busy} onClick={() => void run(true)}>Copy reminder</Button>
    </>}
  </section>;
}
