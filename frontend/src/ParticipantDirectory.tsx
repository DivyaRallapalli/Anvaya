import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { ApiError } from './api';
import type { authClient } from './auth';
import type { Participant, ParticipantPage } from './participants';
import { Button, EmptyState, ErrorState, Field, Loading, Status } from './ui';

type View = { kind: 'list' } | { kind: 'create' } | { kind: 'detail'; id: string } | { kind: 'edit'; id: string };
function message(failure: unknown) {
  if (failure instanceof ApiError) {
    if (failure.problem?.code === 'VALIDATION_FAILED') return 'Check the highlighted fields and try again.';
    if (failure.problem?.code === 'RESOURCE_NOT_FOUND') return 'Participant could not be found.';
    if (failure.problem?.code === 'CSRF_INVALID') return 'Your security token has changed. Please submit again.';
    if (failure.kind === 'network' || failure.problem?.code === 'COMMAND_OUTCOME_UNKNOWN')
      return 'The result is uncertain. Check the directory before submitting again.';
  }
  return 'The request could not be completed. Please try again.';
}

export function ParticipantDirectory({ client }: { client: ReturnType<typeof authClient> }) {
  const [view, setView] = useState<View>({ kind: 'list' });
  const [page, setPage] = useState(0);
  const [list, setList] = useState<ParticipantPage>();
  const [profile, setProfile] = useState<Participant>();
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [issues, setIssues] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);
  const pending = useRef<AbortController | null>(null);

  useEffect(() => {
    return () => pending.current?.abort();
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    if (view.kind === 'create' || view.kind === 'edit') return;
    const request = view.kind === 'list'
      ? client.listParticipants(page, controller.signal).then(setList)
      : client.getParticipant(view.id, controller.signal).then(setProfile);
    void request.catch(failure => {
      if (!controller.signal.aborted) setError(message(failure));
    }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [client, view, page, retry]);

  function navigate(next: View) {
    setError(''); setIssues({}); setNotice('');
    setLoading(next.kind === 'list' || next.kind === 'detail');
    setView(next);
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current) return;
    const data = new FormData(event.currentTarget);
    const name = String(data.get('name') ?? '');
    const contactEmail = String(data.get('contactEmail') ?? '') || null;
    const contactPhone = String(data.get('contactPhone') ?? '') || null;
    setError(''); setIssues({});
    if (!name.trim()) { setIssues({ name: 'Enter a participant name.' }); return; }
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    try {
      const saved = await client.saveParticipant({ name, contactEmail, contactPhone },
        view.kind === 'edit' ? view.id : undefined, controller.signal);
      if (controller.signal.aborted) return;
      navigate({ kind: 'detail', id: saved.id });
      setNotice(view.kind === 'edit' ? 'Participant updated.' : 'Participant created.');
    } catch (failure) {
      if (controller.signal.aborted) return;
      setError(message(failure));
      if (failure instanceof ApiError) setIssues(Object.fromEntries((failure.problem?.errors ?? []).map(issue => [issue.field, issue.message])));
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  const editing = view.kind === 'edit';
  return <section className="participant-directory" aria-labelledby="participants-title">
    <h2 id="participants-title">Participants</h2>
    {notice && <Status>{notice}</Status>}
    {error && <ErrorState>{error}</ErrorState>}
    {view.kind !== 'list' && <Button disabled={busy} onClick={() => navigate({ kind: 'list' })}>Back to directory</Button>}
    {(view.kind === 'create' || editing) ? <form className="card participant-form" onSubmit={save} noValidate>
      <h3>{editing ? 'Edit participant' : 'Create participant'}</h3>
      <Field label="Name" name="name" required defaultValue={editing ? profile?.name : ''} error={issues.name} disabled={busy} />
      <Field label="Contact email (optional)" name="contactEmail" type="text" inputMode="email" defaultValue={editing ? profile?.contactEmail ?? '' : ''} error={issues.contactEmail} disabled={busy} />
      <Field label="Contact phone (optional)" name="contactPhone" type="tel" defaultValue={editing ? profile?.contactPhone ?? '' : ''} error={issues.contactPhone} disabled={busy} />
      <Button type="submit" disabled={busy}>{busy ? 'Saving…' : 'Save participant'}</Button>
    </form> : loading ? <Loading>Loading participants…</Loading> : error ?
      <Button onClick={() => { setError(''); setLoading(true); setRetry(value => value + 1); }}>Retry</Button> :
      view.kind === 'detail' && profile ? <div className="card participant-form">
        <h3>{profile.name}</h3>
        <dl><dt>Contact email</dt><dd>{profile.contactEmail ?? 'Not provided'}</dd>
          <dt>Contact phone</dt><dd>{profile.contactPhone ?? 'Not provided'}</dd></dl>
        <Button onClick={() => navigate({ kind: 'edit', id: profile.id })}>Edit participant</Button>
      </div> : view.kind === 'list' && list && <>
        <Button onClick={() => navigate({ kind: 'create' })}>Add participant</Button>
        {list.items.length === 0 ? <EmptyState title="No participants on this page">Add a participant to your directory.</EmptyState> :
          <ul className="participant-list">{list.items.map(item => <li key={item.id}>
            <Button onClick={() => navigate({ kind: 'detail', id: item.id })}>{item.name}</Button>
          </li>)}</ul>}
        <div className="participant-pagination">
          <Button disabled={page === 0} onClick={() => { setLoading(true); setPage(page - 1); }}>Previous</Button>
          <span>Page {page + 1} · {list.totalItems} participants</span>
          <Button disabled={BigInt(page + 1) * BigInt(list.size) >= BigInt(list.totalItems)} onClick={() => { setLoading(true); setPage(page + 1); }}>Next</Button>
        </div>
      </>}
  </section>;
}
