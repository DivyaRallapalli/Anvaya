import { useEffect, useState } from 'react';
import type { authClient } from './auth';
import type { AttemptPage, DeliveryPage } from './collections';
import { Button, ErrorState, Loading } from './ui';

export function AttemptHistory({ client, obligationId, latestNumber }: {
  client: ReturnType<typeof authClient>; obligationId: string; latestNumber: number | undefined;
}) {
  const [page, setPage] = useState(0);
  const [data, setData] = useState<AttemptPage>();
  const [error, setError] = useState(false);
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    async function load() {
      try {
        const result = await client.listAttempts(obligationId, page, controller.signal);
        if (controller.signal.aborted) return;
        if (result.items.some(item => item.obligationId !== obligationId)) throw new Error('Unexpected obligation');
        setData(result);
        setError(false);
        if (page === 0 && result.items.some(item => item.status === 'PENDING')) timer = setTimeout(() => void load(), 3000);
      } catch {
        if (!controller.signal.aborted) setError(true);
      }
    }
    void load();
    return () => { controller.abort(); clearTimeout(timer); };
  }, [client, obligationId, page, refresh, latestNumber]);

  function navigate(next: number) {
    setPage(next);
    setData(undefined);
    setError(false);
  }

  return <section aria-label="Payment attempt history">
    <h3>Payment attempt history</h3>
    <Button onClick={() => { setError(false); setRefresh(value => value + 1); }}>Refresh attempts</Button>
    {error && <ErrorState>Attempt history could not be refreshed. Try again.</ErrorState>}
    {!error && !data && <Loading>Loading attempts…</Loading>}
    {data?.items.length === 0 && <p>No payment attempts.</p>}
    {data?.items.map(item => <div className="obligation-row" key={item.id}>
      <div><strong>Attempt {item.attemptNumber} · {item.status}</strong>
        <p>Initiated (UTC) {item.initiatedAt}</p>
        <p>Deadline (UTC) {item.deadlineAt}</p>
        {item.resolvedAt && <p>Resolved (UTC) {item.resolvedAt}</p>}
        {item.failureReason && <p>Reason {item.failureReason}</p>}
        {item.acceptedPaymentId && <p>Accepted payment {item.acceptedPaymentId}</p>}
        <DeliveryHistory client={client} obligationId={obligationId} attemptId={item.id} />
      </div>
    </div>)}
    {data && <div aria-label="Attempt history pages">
      <Button disabled={page === 0} onClick={() => navigate(page - 1)}>Previous attempts</Button>
      <span> Page {page + 1} </span>
      <Button disabled={BigInt(page + 1) * BigInt(data.size) >= BigInt(data.totalItems)} onClick={() => navigate(page + 1)}>Next attempts</Button>
    </div>}
  </section>;
}

function DeliveryHistory({ client, obligationId, attemptId }: { client: ReturnType<typeof authClient>; obligationId: string; attemptId: string }) {
  const [open, setOpen] = useState(false);
  const [page, setPage] = useState(0);
  const [data, setData] = useState<DeliveryPage>();
  const [error, setError] = useState(false);
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    if (!open) return;
    const controller = new AbortController();
    void client.listDeliveries(obligationId, attemptId, page, controller.signal).then(result => {
      if (controller.signal.aborted) return;
      if (result.items.some(item => item.attemptId !== attemptId)) throw new Error('Unexpected attempt');
      setData(result);
      setError(false);
    }).catch(() => { if (!controller.signal.aborted) setError(true); });
    return () => controller.abort();
  }, [client, obligationId, attemptId, open, page, refresh]);
  return <div>
    <Button aria-expanded={open} onClick={() => setOpen(value => !value)}>{open ? 'Hide delivery history' : 'Show delivery history'}</Button>
    {open && <div aria-label="Result delivery history">
      <Button onClick={() => { setData(undefined); setError(false); setRefresh(value => value + 1); }}>Refresh deliveries</Button>
      {error ? <ErrorState>Delivery history could not be loaded.</ErrorState> : !data ? <Loading>Loading deliveries…</Loading> : <>
        {data.items.length === 0 && <p>No recorded deliveries.</p>}
        {data.items.map(item => <div key={item.id}>
          <p>{item.receivedOutcome} · {item.classification} · {item.disposition}</p>
          {item.reasonCode && <p>Reason {item.reasonCode}</p>}
          <p>Result {item.resultId}</p><p>Received (UTC) {item.receivedAt}</p><p>Processed (UTC) {item.processedAt}</p>
        </div>)}
        <Button disabled={page === 0} onClick={() => { setData(undefined); setPage(page - 1); }}>Previous deliveries</Button>
        <Button disabled={BigInt(page + 1) * BigInt(data.size) >= BigInt(data.totalItems)} onClick={() => { setData(undefined); setPage(page + 1); }}>Next deliveries</Button>
      </>}
    </div>}
  </div>;
}
