import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import type { authClient } from './auth';
import type { Group, GroupPage } from './groups';
import type { ParticipantPage } from './participants';
import { ApiError } from './api';
import { Button, EmptyState, ErrorState, Field, Loading, Status } from './ui';

type View = { kind: 'list' } | { kind: 'create' } | { kind: 'detail'; id: string };
type Pagination = { page: number; size: number; totalItems: string };

function Pager({ data, label, onPage, disabled }: {
  data: Pagination; label: string; onPage: (page: number) => void; disabled: boolean;
}) {
  return <nav className="participant-pagination" aria-label={label}>
    <Button disabled={disabled || data.page === 0} onClick={() => onPage(data.page - 1)}>Previous</Button>
    <span>Page {data.page + 1} · {data.totalItems} total</span>
    <Button disabled={disabled || BigInt(data.page + 1) * BigInt(data.size) >= BigInt(data.totalItems)}
      onClick={() => onPage(data.page + 1)}>Next</Button>
  </nav>;
}

function message(failure: unknown) {
  if (failure instanceof ApiError) {
    if (failure.problem?.code === 'RESOURCE_NOT_FOUND') return 'Group or participant could not be found.';
    if (failure.problem?.code === 'VALIDATION_FAILED') return 'Check the group name and try again.';
    if (failure.problem?.code === 'CSRF_INVALID') return 'Your security token has changed. Please submit again.';
    if (failure.kind === 'network' || failure.problem?.code === 'COMMAND_OUTCOME_UNKNOWN')
      return 'The result is uncertain. Refresh the directory or group to check the saved state.';
  }
  return 'The request could not be completed. Please try again.';
}

export function GroupDirectory({ client }: { client: ReturnType<typeof authClient> }) {
  const [view, setView] = useState<View>({ kind: 'list' });
  const [page, setPage] = useState(0);
  const [memberPage, setMemberPage] = useState(0);
  const [choicePage, setChoicePage] = useState(0);
  const [list, setList] = useState<GroupPage>();
  const [detail, setDetail] = useState<Group>();
  const [members, setMembers] = useState<ParticipantPage>();
  const [choices, setChoices] = useState<ParticipantPage>();
  const [selected, setSelected] = useState('');
  const [error, setError] = useState('');
  const [issue, setIssue] = useState('');
  const [notice, setNotice] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);
  const pending = useRef<AbortController | null>(null);

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (view.kind === 'create') return;
    const controller = new AbortController();
    const signal = controller.signal;
    const load = async () => {
      if (view.kind === 'list') {
        const result = await client.listGroups(page, signal);
        if (!signal.aborted) setList(result);
      } else {
        const [group, roster, participants] = await Promise.all([
          client.getGroup(view.id, signal), client.listMembers(view.id, memberPage, signal),
          client.listParticipants(choicePage, signal),
        ]);
        if (signal.aborted) return;
        setDetail(group);
        if (roster.items.length === 0 && memberPage > 0) {
          setMemberPage(memberPage - 1);
          return;
        }
        setMembers(roster);
        setChoices(participants);
      }
    };
    void load().catch(failure => {
      if (!signal.aborted) setError(message(failure));
    }).finally(() => { if (!signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [client, view, page, memberPage, choicePage, retry]);

  function navigate(next: View) {
    setError(''); setIssue(''); setNotice(''); setSelected('');
    setDetail(undefined); setMembers(undefined); setChoices(undefined);
    setMemberPage(0); setChoicePage(0);
    setLoading(next.kind !== 'create'); setView(next);
  }

  function refresh() {
    setError(''); setLoading(true); setRetry(value => value + 1);
  }

  async function mutate(action: (signal: AbortSignal) => Promise<void>) {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true); setError(''); setNotice('');
    try { await action(controller.signal); }
    catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
        if (failure instanceof ApiError) setIssue(failure.problem?.errors.find(item => item.field === 'name')?.message ?? '');
      }
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const name = String(new FormData(event.currentTarget).get('name') ?? '');
    setIssue('');
    if (!name.trim() || [...name].length > 120) { setIssue('Enter a group name of 1–120 characters.'); return; }
    void mutate(async signal => {
      const saved = await client.createGroup(name, signal);
      if (signal.aborted) return;
      navigate({ kind: 'detail', id: saved.id });
      setNotice('Group created.');
    });
  }

  function changeMember(participant: string, add: boolean) {
    if (view.kind !== 'detail') return;
    const id = view.id;
    void mutate(async signal => {
      if (add) await client.addMember(id, participant, signal);
      else await client.removeMember(id, participant, signal);
      if (signal.aborted) return;
      setSelected('');
      setNotice(add ? 'Participant included in group.' : 'Participant removed from group.');
      refresh();
    });
  }

  return <section className="participant-directory" aria-labelledby="groups-title">
    <h2 id="groups-title">Groups</h2>
    {notice && <Status>{notice}</Status>}
    {error && <ErrorState>{error}</ErrorState>}
    {view.kind !== 'list' && <Button disabled={busy} onClick={() => navigate({ kind: 'list' })}>Back to groups</Button>}
    {view.kind === 'create' ? <form className="card participant-form" onSubmit={create} noValidate>
      <h3>Create group</h3>
      <Field label="Group name" name="name" required error={issue || undefined} disabled={busy} />
      <Button type="submit" disabled={busy}>{busy ? 'Saving…' : 'Save group'}</Button>
    </form> : loading ? <Loading>Loading groups…</Loading> : error ? <Button onClick={refresh}>Refresh</Button> :
      view.kind === 'list' && list ? <>
        <Button onClick={() => navigate({ kind: 'create' })}>Create group</Button>
        {list.items.length === 0 ? <EmptyState title="No groups on this page">Create a group to manage its roster.</EmptyState> :
          <ul className="participant-list">{list.items.map(item => <li key={item.id}>
            <Button onClick={() => navigate({ kind: 'detail', id: item.id })}>{item.name} · {item.memberCount} members</Button>
          </li>)}</ul>}
        <Pager data={list} label="Group pages" disabled={busy} onPage={value => { setLoading(true); setPage(value); }} />
      </> : detail && members && choices && <div className="card participant-form">
        <h3>{detail.name}</h3>
        <p>{detail.memberCount} members</p>
        <h4>Current members</h4>
        {members.items.length === 0 ? <p>No members yet.</p> : <ul className="group-members">
          {members.items.map(item => <li key={item.id}><span>{item.name} (#{item.id})</span>
            <Button disabled={busy} aria-label={`Remove ${item.name} (#${item.id})`}
              onClick={() => changeMember(item.id, false)}>Remove</Button></li>)}
        </ul>}
        <Pager data={members} label="Member pages" disabled={busy} onPage={value => { setLoading(true); setMemberPage(value); }} />
        <form className="participant-form" onSubmit={event => { event.preventDefault(); if (selected) changeMember(selected, true); }}>
          <h4>Add existing participant</h4>
          {choices.items.length === 0 ? <p>No participants on this page. Create participants in your directory.</p> :
            <div className="field">
              <label htmlFor="group-participant">Select participant</label>
              <select id="group-participant" value={selected} disabled={busy} onChange={event => setSelected(event.target.value)}>
                <option value="">Choose a participant</option>
                {choices.items.map(item => <option value={item.id} key={item.id}>{item.name} (#{item.id})</option>)}
              </select>
            </div>}
          <Button type="submit" disabled={busy || !selected}>Add to group</Button>
          <Pager data={choices} label="Participant choices pages" disabled={busy}
            onPage={value => { setSelected(''); setLoading(true); setChoicePage(value); }} />
        </form>
      </div>}
  </section>;
}
