import { useEffect, useState } from 'react';
import type { authClient } from './auth';
import type { AttemptPage } from './collections';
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
      </div>
    </div>)}
    {data && <div aria-label="Attempt history pages">
      <Button disabled={page === 0} onClick={() => navigate(page - 1)}>Previous attempts</Button>
      <span> Page {page + 1} </span>
      <Button disabled={BigInt(page + 1) * BigInt(data.size) >= BigInt(data.totalItems)} onClick={() => navigate(page + 1)}>Next attempts</Button>
    </div>}
  </section>;
}
