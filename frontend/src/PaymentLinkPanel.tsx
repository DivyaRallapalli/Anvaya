import { useEffect, useRef, useState } from 'react';
import type { authClient } from './auth';
import type { PaymentLink } from './paymentLinks';
import { ApiError } from './api';
import { Button, ErrorState, Field, Loading, Status } from './ui';

type Metadata = Omit<PaymentLink, 'shareUrl'>;

export function PaymentLinkPanel({ client, obligationId, payable }: {
  client: ReturnType<typeof authClient>; obligationId: string; payable: boolean;
}) {
  const [link, setLink] = useState<Metadata>();
  const [fallback, setFallback] = useState('');
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(true);
  const [confirm, setConfirm] = useState<'revoke' | 'regenerate'>();
  const active = useRef<AbortController | null>(null);

  function review(result: PaymentLink) {
    if (result.obligationId !== obligationId) throw new Error('Unexpected obligation');
    const { shareUrl, ...metadata } = result;
    setLink(metadata);
    return shareUrl;
  }

  async function run(action: 'load' | 'copy' | 'revoke' | 'regenerate') {
    active.current?.abort();
    const controller = new AbortController();
    active.current = controller;
    const signal = controller.signal;
    setBusy(true); setFallback(''); setNotice(''); setError(''); setConfirm(undefined);
    try {
      if (action === 'revoke' || action === 'regenerate') {
        if (!link) return;
        const result = action === 'revoke'
          ? await client.revokePaymentLink(obligationId, link.id, signal)
          : await client.regeneratePaymentLink(obligationId, link.id, signal);
        signal.throwIfAborted();
        review(result);
        setNotice(action === 'revoke' ? 'Payment link revoked.' : 'Replacement link created.');
        return;
      }
      const result = await client.getPaymentLink(obligationId, signal);
      signal.throwIfAborted();
      const url = review(result);
      if (action === 'copy') {
        if (result.id !== link?.id || result.status !== 'VALID' || !url) {
          setError('The payment link changed. Review its current status before copying.');
          return;
        }
        try {
          if (!navigator.clipboard) throw new Error('Clipboard unavailable');
          await navigator.clipboard.writeText(url);
          if (!signal.aborted) setNotice('Payment link copied.');
        } catch {
          if (!signal.aborted && document.visibilityState === 'visible') setFallback(url);
        }
      }
    } catch (failure) {
      if (signal.aborted) return;
      const code = failure instanceof ApiError ? failure.problem?.code : undefined;
      setLink(undefined);
      setError(code === 'STALE_PAYMENT_LINK' ? 'The link has changed. Reload the current link.'
        : code === 'ALREADY_PAID' ? 'This obligation is already paid.'
        : code === 'OBLIGATION_CANCELLED' ? 'This obligation is cancelled.'
        : code === 'LINK_CREDENTIAL_UNAVAILABLE' ? 'The link credential is unavailable. Reload or contact the operator.'
        : code === 'RATE_LIMIT_EXCEEDED' ? 'Too many requests. Wait before refreshing.'
        : 'The link request could not be completed. Reload the current link before trying again.');
    } finally {
      if (!signal.aborted) setBusy(false);
    }
  }

  useEffect(() => {
    void run('load');
    const clear = () => {
      if (document.visibilityState === 'hidden') {
        active.current?.abort();
        setFallback(''); setNotice(''); setBusy(false);
      }
    };
    const depart = () => { active.current?.abort(); setFallback(''); setNotice(''); setBusy(false); };
    document.addEventListener('visibilitychange', clear);
    window.addEventListener('pagehide', depart);
    const restored = (event: PageTransitionEvent) => { if (event.persisted) void run('load'); };
    window.addEventListener('pageshow', restored);
    return () => {
      active.current?.abort();
      document.removeEventListener('visibilitychange', clear);
      window.removeEventListener('pagehide', depart);
      window.removeEventListener('pageshow', restored);
    };
    // This panel is keyed to its obligation and account and first loads on mount.
  }, []);

  return <section aria-label="Payment link management">
    <h3>Payment link</h3>
    {busy && <Loading>Checking payment link…</Loading>}
    {error && <ErrorState>{error}</ErrorState>}
    {notice && <Status>{notice}</Status>}
    {link && <p>Current link: {link.status === 'VALID' ? 'Available' : 'Revoked'}</p>}
    <div className="participant-pagination">
      <Button disabled={busy} onClick={() => void run('load')}>Reload link</Button>
      {link?.status === 'VALID' && <>
        <Button disabled={busy} onClick={() => void run('copy')}>Copy payment link</Button>
        <Button disabled={busy} onClick={() => { setFallback(''); setConfirm('revoke'); }}>Revoke link</Button>
      </>}
      {link && payable && <Button disabled={busy} onClick={() => { setFallback(''); setConfirm('regenerate'); }}>Regenerate link</Button>}
    </div>
    {confirm && <div role="group" aria-label="Confirm link change">
      <p>{confirm === 'revoke' ? 'Revoke this link? Recipients will lose access immediately.'
        : 'Create a replacement link? The previous link will stop working.'}</p>
      <Button disabled={busy} onClick={() => void run(confirm)}>Confirm {confirm === 'revoke' ? 'revocation' : 'regeneration'}</Button>
      <Button onClick={() => setConfirm(undefined)}>Keep current link</Button>
    </div>}
    {fallback && <div>
      <p>Clipboard copying could not be confirmed. Select the private link and copy it manually, or try Copy payment link again.</p>
      <Field label="Private payment link" value={fallback} readOnly onFocus={event => event.target.select()}
        autoComplete="off" spellCheck={false} />
    </div>}
  </section>;
}
