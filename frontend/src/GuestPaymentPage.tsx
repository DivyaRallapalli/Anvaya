import { useEffect, useRef, useState } from 'react';
import { ApiError } from './api';
import { fetchGuestRequest, initiateGuestAttempt } from './paymentLinks';
import type { GuestRequest } from './paymentLinks';
import { formatInr } from './precision';
import { AppShell, Button, ErrorState, Loading } from './ui';

/** Strip before mounting or starting any guest or collector API requests. */
export function guestCredential() {
  const fragment = window.location.hash;
  window.history.replaceState(null, '', '/pay');
  return { token: fragment.slice(1), clear() { this.token = ''; } };
}

export function GuestPaymentPage({ credential }: { credential: ReturnType<typeof guestCredential> }) {
  const [request, setRequest] = useState<GuestRequest>();
  const [loading, setLoading] = useState(Boolean(credential.token));
  const [error, setError] = useState('');
  const [retry, setRetry] = useState(0);
  const [submitting, setSubmitting] = useState(false);
  const [notice, setNotice] = useState('');
  const submission = useRef<AbortController | null>(null);

  async function start() {
    if (submission.current || !request?.canStartNewAttempt || !credential.token || error || loading) return;
    const controller = new AbortController();
    submission.current = controller;
    setSubmitting(true);
    setNotice('');
    try {
      await initiateGuestAttempt(credential.token, request.latestAttempt?.attemptNumber ?? null, controller.signal);
    } catch {
      if (!controller.signal.aborted) setNotice('The attempt response could not be confirmed. Review the refreshed payment status before trying again.');
    } finally {
      if (!controller.signal.aborted) {
        submission.current = null;
        setSubmitting(false);
        setLoading(true);
        setRetry(value => value + 1);
      }
    }
  }

  useEffect(() => {
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const clear = () => {
      clearTimeout(timer);
      controller.abort();
      submission.current?.abort();
      submission.current = null;
      setSubmitting(false);
      setNotice('');
      credential.clear();
      setRequest(undefined);
      setLoading(false);
    };
    window.addEventListener('pagehide', clear);
    const restored = (event: PageTransitionEvent) => { if (event.persisted) clear(); };
    window.addEventListener('pageshow', restored);
    const reopen = (event: PopStateEvent | HashChangeEvent) => {
      if (window.location.pathname !== '/pay') { clear(); return; }
      if (!window.location.hash) {
        if (event.type === 'popstate') clear();
        return;
      }
      clear();
      credential.token = window.location.hash.slice(1);
      window.history.replaceState(null, '', '/pay');
      setError('');
      setLoading(true);
      setRetry(value => value + 1);
    };
    window.addEventListener('popstate', reopen);
    window.addEventListener('hashchange', reopen);
    if (credential.token && !/^[A-Za-z0-9_-]{43}$/u.test(credential.token)) {
      credential.clear();
      setError('This payment link is invalid or revoked.');
      setLoading(false);
    } else if (credential.token) {
      const refresh = () => void fetchGuestRequest(credential.token, controller.signal).then(value => {
        if (controller.signal.aborted) return;
        setRequest(value);
        setError('');
        if (value.pollAfterSeconds !== null) timer = setTimeout(refresh, Math.min(2147483647, value.pollAfterSeconds * 1000));
      }).catch(failure => {
        if (controller.signal.aborted) return;
        if (failure instanceof ApiError && failure.problem?.status === 404) {
          credential.clear();
          setRequest(undefined);
          setError('This payment link is invalid or revoked.');
        } else setError('The payment request could not be loaded. Please try again.');
      }).finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
      refresh();
    }
    return () => {
      clearTimeout(timer);
      controller.abort();
      submission.current?.abort();
      submission.current = null;
      window.removeEventListener('pagehide', clear);
      window.removeEventListener('pageshow', restored);
      window.removeEventListener('popstate', reopen);
      window.removeEventListener('hashchange', reopen);
    };
  }, [credential, retry]);

  return <AppShell><section className="card guest-request">
    <h1>Payment request</h1>
    {loading && <Loading>Loading payment request…</Loading>}
    {error && <ErrorState>{error}</ErrorState>}
    {notice && <p role="status">{notice}</p>}
    {!loading && !credential.token && <p>Reopen the original payment link to continue.</p>}
    {!loading && error && credential.token && <Button onClick={() => { setLoading(true); setError(''); setRetry(value => value + 1); }}>Retry</Button>}
    {request && <>
      <h2>{request.collectionTitle}</h2>
      <dl>
        <dt>Collector</dt><dd>{request.collectorDisplayName}</dd>
        <dt>Participant</dt><dd>{request.participantLabel}</dd>
        <dt>Amount</dt><dd>{formatInr(request.amountPaise)}</dd>
        <dt>Due date (IST)</dt><dd>{request.dueDate}</dd>
        <dt>Obligation status</dt><dd>{request.obligationStatus}</dd>
        <dt>Payment status</dt><dd>{request.obligationStatus === 'PAID' ? 'Paid' :
          request.obligationStatus === 'CANCELLED' ? 'Cancelled' : 'No accepted payment'}</dd>
      </dl>
      {request.latestAttempt && <div role="status">
        <p>Attempt {request.latestAttempt.attemptNumber} · {request.latestAttempt.status}
          {request.latestAttempt.failureReason && ` · ${request.latestAttempt.failureReason}`}</p>
        <p>Initiated (UTC) {request.latestAttempt.initiatedAt}</p>
        <p>Deadline (UTC) {request.latestAttempt.deadlineAt}</p>
        {request.latestAttempt.resolvedAt && <p>Resolved (UTC) {request.latestAttempt.resolvedAt}</p>}
        {request.latestAttempt.status === 'PENDING' && <p>Awaiting the recorded attempt outcome. You can reopen the original link later.</p>}
      </div>}
      <p>Simulated payment only. No real funds are transferred.</p>
      {request.latestAttempt?.status === 'SUCCEEDED' && <p role="status">Simulated payment successful.</p>}
      {request.latestAttempt?.status === 'FAILED' && <p role="status">{request.latestAttempt.failureReason === 'TIMEOUT'
        ? 'The attempt timed out.' : 'The attempt did not complete successfully.'}</p>}
      {request.canStartNewAttempt && <Button disabled={loading || submitting || !!error} onClick={() => void start()}>
        {submitting ? 'Submitting…' : request.latestAttempt ? 'Retry simulated payment' : 'Start simulated payment'}
      </Button>}
    </>}
  </section></AppShell>;
}
