import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import type { authClient } from './auth';
import { ReminderPanel } from './ReminderPanel';
import { PaymentLinkPanel } from './PaymentLinkPanel';
import { ManualPaymentPanel } from './ManualPaymentPanel';
import { AttemptHistory } from './AttemptHistory';
import type { ActivationResult, Draft, Collection, CollectionPage, Preview, Activated, ObligationPage, ObligationDetail, Reconciliation, Totals } from './collections';
import { clearActivationRecovery, readActivationRecovery, rememberActivation, paymentChannelLabel } from './collections';
import type { GroupPage } from './groups';
import type { ParticipantPage } from './participants';
import { ApiError } from './api';
import { boundedInteger, decimalToPaise, formatInr, istDate, paiseToDecimal } from './precision';
import { Button, Card, EmptyState, ErrorState, Field, Loading, Status } from './ui';

type Client = ReturnType<typeof authClient>;
type View = { kind: 'list' } | { kind: 'create' } | { kind: 'detail'; id: string } | { kind: 'recovery' };
function message(failure: unknown) {
  if (failure instanceof ApiError) {
    switch (failure.problem?.code) {
      case 'ROSTER_CHANGED': return 'The group roster has changed. Refresh the preview and edit the selection before activating.';
      case 'EMPTY_PARTICIPANT_SELECTION': return 'Select at least one participant before activating.';
      case 'STALE_DRAFT_VERSION': return 'This draft has changed. Reload the preview and review the current terms.';
      case 'RESOURCE_NOT_FOUND': return 'Collection, group or selected participant is unavailable. Refresh the roster and review your selection.';
      case 'INVALID_PARTICIPANT_SELECTION': return 'Select at most 500 unique members. Choose a subset for larger rosters.';
      case 'CSRF_INVALID': return 'Your security token has changed. Submit again.';
      case 'VALIDATION_FAILED': return 'Check the title, amount, date and selection.';
      case 'COLLECTION_ACTIVATED': return 'This collection has already been activated.';
    }
    if (failure.kind === 'network' || failure.problem?.code === 'COMMAND_OUTCOME_UNKNOWN')
      return 'The result is uncertain. Return to the directory and check saved drafts before retrying.';
  }
  return 'The request could not be completed. Please try again.';
}
function Pager({ data, label, onPage }: { data: { page: number; size: number; totalItems: string }; label: string; onPage: (page: number) => void }) {
  return <nav className="participant-pagination" aria-label={label}>
    <Button disabled={data.page === 0} onClick={() => onPage(data.page - 1)}>Previous</Button>
    <span>Page {data.page + 1} · {data.totalItems} total</span>
    <Button disabled={BigInt(data.page + 1) * BigInt(data.size) >= BigInt(data.totalItems)} onClick={() => onPage(data.page + 1)}>Next</Button>
  </nav>;
}

function DraftForm({ client, initial, groupId: fixedGroup, saved, cancel }: {
  client: Client; initial?: Preview; groupId?: string; saved: (draft: Draft) => void; cancel: () => void;
}) {
  const [groupId, setGroupId] = useState(fixedGroup ?? '');
  const [groups, setGroups] = useState<GroupPage>();
  const [groupPage, setGroupPage] = useState(0);
  const [members, setMembers] = useState<ParticipantPage>();
  const [memberPage, setMemberPage] = useState(0);
  const [defaultRoster, setDefaultRoster] = useState(!initial);
  const [chosen, setChosen] = useState(() => new Set(initial?.participants.map(p => p.id)));
  const [title, setTitle] = useState(initial?.title ?? '');
  const [amount, setAmount] = useState(initial ? paiseToDecimal(initial.amountPaise) : '');
  const [date, setDate] = useState(initial?.dueDate ?? '');
  const [error, setError] = useState('');
  const [issues, setIssues] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [stale, setStale] = useState(false);
  const [rosterLoading, setRosterLoading] = useState(!!groupId);
  const [groupsLoading, setGroupsLoading] = useState(!fixedGroup);
  const [retry, setRetry] = useState(0);
  const pending = useRef<AbortController | null>(null);

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (fixedGroup) return;
    const controller = new AbortController();
    client.listGroups(groupPage, controller.signal).then(data => {
      if (!controller.signal.aborted) setGroups(data);
    }).catch(failure => { if (!controller.signal.aborted) setError(message(failure)); })
      .finally(() => { if (!controller.signal.aborted) setGroupsLoading(false); });
    return () => controller.abort();
  }, [client, fixedGroup, groupPage, retry]);
  useEffect(() => {
    if (!groupId) return;
    const controller = new AbortController();
    client.listMembers(groupId, memberPage, controller.signal).then(data => {
      if (!controller.signal.aborted) setMembers(data);
    }).catch(failure => { if (!controller.signal.aborted) setError(message(failure)); })
      .finally(() => { if (!controller.signal.aborted) setRosterLoading(false); });
    return () => controller.abort();
  }, [client, groupId, memberPage, retry]);

  function toggle(id: string, checked: boolean) {
    setChosen(previous => {
      const next = new Set(previous);
      if (checked) next.add(id); else next.delete(id);
      return next;
    });
  }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current || stale) return;
    const errors: Record<string, string> = {};
    if (!groupId) errors.groupId = 'Select a source group.';
    if (!title.trim() || [...title].length > 120) errors.title = 'Enter a title of 1–120 characters.';
    let amountPaise = '';
    try {
      if (!/^(0|[1-9][0-9]*)(\.[0-9]{1,2})?$/u.test(amount)) throw new Error();
      const [whole, fraction = ''] = amount.split('.');
      amountPaise = decimalToPaise(`${whole}.${fraction.padEnd(2, '0')}`);
      boundedInteger(amountPaise);
    } catch { errors.amountPaise = 'Enter a positive INR amount with at most two decimal places within the supported range.'; }
    try { istDate(date); } catch { errors.dueDate = 'Enter a valid calendar date.'; }
    if (chosen.size > 500 || (defaultRoster && members && BigInt(members.totalItems) > 500n))
      errors.participantIds = 'Choose at most 500 participants.';
    setIssues(errors); setError('');
    if (Object.keys(errors).length) return;
    const controller = new AbortController();
    pending.current = controller; setBusy(true);
    try {
      const terms = { title, amountPaise, dueDate: date };
      const draft = initial
        ? await client.editDraft(initial.collectionId, { ...terms, expectedDraftVersion: initial.draftVersion, participantIds: [...chosen] }, controller.signal)
        : await client.createCollection({ ...terms, groupId, ...(defaultRoster ? {} : { participantIds: [...chosen] }) }, controller.signal);
      if (!controller.signal.aborted) saved(draft);
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
        if (failure instanceof ApiError) {
          setStale(failure.problem?.code === 'STALE_DRAFT_VERSION');
          setIssues(Object.fromEntries((failure.problem?.errors ?? []).map(issue => [issue.field, issue.message])));
        }
      }
    } finally {
      pending.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  return <Card title={initial ? 'Edit draft' : 'Create collection'}>
    {error && <ErrorState>{error}</ErrorState>}
    <form onSubmit={submit} noValidate>
      <fieldset disabled={busy || stale}>
        {!fixedGroup && <div className="field">
          <label htmlFor="collection-group">Source group</label>
          {groupsLoading && <Loading>Loading groups…</Loading>}
          <select id="collection-group" value={groupId} aria-invalid={!!issues.groupId} onChange={event => {
            setGroupId(event.target.value); setMemberPage(0); setMembers(undefined); setRosterLoading(!!event.target.value);
            setChosen(new Set()); setDefaultRoster(true);
          }}>
            <option value="">Select a group</option>
            {groupId && !groups?.items.some(group => group.id === groupId) && <option value={groupId}>Selected group</option>}
            {groups?.items.map(group => <option key={group.id} value={group.id}>{group.name} ({group.memberCount} members)</option>)}
          </select>
          {issues.groupId && <ErrorState>{issues.groupId}</ErrorState>}
          {groups && <Pager data={groups} label="Group pages" onPage={page => { setGroupsLoading(true); setGroupPage(page); }} />}
          {groups?.totalItems === '0' && <p>Create a reusable group in Groups first.</p>}
        </div>}
        <Field label="Collection title" name="title" value={title} onChange={event => setTitle(event.target.value)} required error={issues.title} />
        <Field label="Amount per participant (INR)" name="amount" inputMode="decimal" required value={amount} onChange={event => setAmount(event.target.value)} error={issues.amountPaise} />
        <Field label="Due date (IST)" name="dueDate" type="date" required value={date} onChange={event => setDate(event.target.value)} error={issues.dueDate} />
        {groupId && <fieldset>
          <legend>Participant selection</legend>
          {!initial && <>
            <label><input type="radio" name="selectionMode" checked={defaultRoster} onChange={() => setDefaultRoster(true)} /> Current group roster</label>
            <label><input type="radio" name="selectionMode" checked={!defaultRoster} onChange={() => setDefaultRoster(false)} /> Choose participants</label>
          </>}
          {rosterLoading && <Loading>Loading roster…</Loading>}
          {members?.items.length === 0 && <p>No current group members.</p>}
          {members?.items.map(member => <label className="collection-choice" key={member.id}>
            <input type="checkbox" checked={defaultRoster || chosen.has(member.id)} disabled={defaultRoster}
              onChange={event => toggle(member.id, event.target.checked)} /> {member.name}
          </label>)}
          {members && <Pager data={members} label="Roster pages" onPage={page => { setRosterLoading(true); setMemberPage(page); }} />}
          {initial?.participants.filter(p => !p.currentGroupMember).map(member => <label className="collection-choice" key={member.id}>
            <input type="checkbox" checked={chosen.has(member.id)} onChange={event => toggle(member.id, event.target.checked)} /> {member.name} (removed from group)
          </label>)}
          {!defaultRoster && <p>{chosen.size} selected</p>}
          {issues.participantIds && <ErrorState>{issues.participantIds}</ErrorState>}
        </fieldset>}
        <Button type="submit" disabled={rosterLoading || groupsLoading}>{busy ? 'Saving…' : 'Save and preview'}</Button>
      </fieldset>
      <Button disabled={busy} onClick={cancel}>{stale ? 'Reload preview' : 'Cancel'}</Button>
      {error && !stale && <Button disabled={busy} onClick={() => { setError(''); setRetry(value => value + 1); }}>Refresh roster</Button>}
    </form>
  </Card>;
}

export function CollectionDirectory({ client, collectorId }: { client: Client; collectorId: string }) {
  const [recovery] = useState(() => readActivationRecovery(collectorId));
  const [view, setView] = useState<View>({ kind: recovery ? 'recovery' : 'list' });
  const [page, setPage] = useState(0);
  const [list, setList] = useState<CollectionPage>();
  const [detail, setDetail] = useState<Collection>();
  const [preview, setPreview] = useState<Preview>();
  const [editing, setEditing] = useState(false);
  const [loading, setLoading] = useState(!recovery);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [retry, setRetry] = useState(0);
  const [confirming, setConfirming] = useState(false);
  const [activating, setActivating] = useState(false);
  const [activationError, setActivationError] = useState('');
  const [needsReview, setNeedsReview] = useState(false);
  const [uncertain, setUncertain] = useState(!!recovery);
  const [activated, setActivated] = useState<ActivationResult>();
  const pendingActivation = useRef<AbortController | null>(null);
  useEffect(() => () => pendingActivation.current?.abort(), []);
  useEffect(() => {
    if (view.kind === 'create' || view.kind === 'recovery') return;
    const controller = new AbortController();
    async function load() {
      if (view.kind === 'list') {
        const data = await client.listCollections(page, controller.signal);
        if (!controller.signal.aborted) setList(data);
      } else if (view.kind === 'detail') {
        const draft = await client.getCollection(view.id, controller.signal);
        const reviewed = draft.status === "DRAFT" ? await client.previewCollection(view.id, controller.signal) : undefined;
        if (!controller.signal.aborted) { setDetail(draft); setPreview(reviewed); }
      }
    }
    void load().catch(failure => { if (!controller.signal.aborted) setError(message(failure)); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [client, view, page, retry]);
  function navigate(next: View) {
    setView(next); setEditing(false); setDetail(undefined); setPreview(undefined);
    setError(''); setNotice(''); setLoading(next.kind !== 'create');
    setConfirming(false); setActivationError(''); setNeedsReview(false); setUncertain(false); setActivated(undefined);
  }
  function refresh() {
    setEditing(false); setError(''); setLoading(true); setRetry(value => value + 1);
    setConfirming(false); setActivationError(''); setNeedsReview(false); setUncertain(false);
  }
  async function activate() {
    const command = view.kind === 'recovery' ? recovery : preview;
    if (!command || (!confirming && view.kind !== 'recovery') || pendingActivation.current || needsReview) return;
    const controller = new AbortController();
    rememberActivation(collectorId, command);
    pendingActivation.current = controller;
    setActivating(true); setActivationError('');
    try {
      const result = await client.activateCollection(command.collectionId, command.draftVersion, controller.signal);
      if (controller.signal.aborted) return;
      if (result.collectionId !== command.collectionId) throw new Error('Unexpected collection');
      clearActivationRecovery();
      setActivated(result); setUncertain(false); setConfirming(false);
      setList(undefined);
    } catch (failure) {
      if (controller.signal.aborted) return;
      const code = failure instanceof ApiError ? failure.problem?.code : undefined;
      if (code === 'STALE_DRAFT_VERSION' || code === 'ROSTER_CHANGED' || code === 'EMPTY_PARTICIPANT_SELECTION' || code === 'RESOURCE_NOT_FOUND') {
        clearActivationRecovery();
        setNeedsReview(true); setConfirming(false); setUncertain(false);
        setActivationError(message(failure));
      } else if (!(failure instanceof ApiError) || failure.kind !== 'http' || code === 'COMMAND_OUTCOME_UNKNOWN' || code === 'UNEXPECTED_RESPONSE') {
        setUncertain(true);
        setActivationError('The activation outcome is uncertain. Check by replaying this same reviewed collection.');
      } else {
        if (!uncertain) clearActivationRecovery();
        setActivationError(message(failure));
      }
    } finally {
      pendingActivation.current = null;
      if (!controller.signal.aborted) setActivating(false);
    }
  }
  function saved(draft: Draft) { navigate({ kind: 'detail', id: draft.id }); setNotice('Draft saved.'); }
  return <section className="participant-directory" aria-labelledby="collections-title">
    <h2 id="collections-title">Collections</h2>
    {view.kind === 'list' && <Button onClick={() => navigate({ kind: 'create' })}>Create collection</Button>}
    {notice && <Status>{notice}</Status>}
    {error && <ErrorState>{error} <Button onClick={refresh}>Retry</Button></ErrorState>}
    {view.kind !== 'list' && <Button disabled={activating || uncertain} onClick={() => navigate({ kind: 'list' })}>Back to collections</Button>}
    {loading && <Loading>Loading collections…</Loading>}
    {view.kind === 'list' && <>
      {!loading && list?.items.length === 0 && <EmptyState title="No collections yet">Create a draft using a reusable group.</EmptyState>}
      {list?.items.map(item => <Card key={item.id} title={item.title}>
        <p>{item.status === "DRAFT" ? "Draft" : "Activated"} · {item.selectedParticipantCount} participants</p>
        {item.status === "DRAFT" ? <p>{formatInr(item.projectedExpectedPaise)}</p> : <FinancialTotals totals={item.totals} />}
        <Button onClick={() => navigate({ kind: 'detail', id: item.id })}>{item.status === "DRAFT" ? "Review" : "View"} {item.title}</Button>
      </Card>)}
      {list && <Pager data={list} label="Collection pages" onPage={next => { setLoading(true); setPage(next); }} />}
    </>}
    {view.kind === 'create' && <DraftForm client={client} saved={saved} cancel={() => navigate({ kind: 'list' })} />}
    {view.kind === 'recovery' && !activated && <Card title="Check activation outcome">
      <p>A collection activation was submitted at reviewed version {recovery?.draftVersion}. Check the result using the same reviewed collection.</p>
      {activationError && <ErrorState>{activationError}</ErrorState>}
      <Button disabled={activating || needsReview} onClick={() => void activate()}>{activating ? 'Checking…' : 'Check activation outcome'}</Button>
    </Card>}
    {activated && <Card title="Collection activated">
      <Status>{activated.issuedObligationCount} {activated.issuedObligationCount === 1 ? 'obligation issued' : 'obligations issued'}.</Status>
      {preview && preview.draftVersion === activated.draftVersion && <p>{preview.title}</p>}
      <p>Issued version {activated.draftVersion}</p>
      {activated.replayed && <p>Confirmed previously completed activation.</p>}
      <Button onClick={() => navigate({ kind: "detail", id: activated.collectionId })}>View collection dashboard</Button>
    </Card>}
    {view.kind === "detail" && detail?.status === "ACTIVATED" && !loading && <ActivatedDashboard key={detail.id} client={client} collection={detail} collectorId={collectorId} />}
    {view.kind === 'detail' && detail?.status === "DRAFT" && preview && !loading && !activated && (editing
      ? <DraftForm client={client} initial={preview} groupId={detail.groupId} saved={saved} cancel={refresh} />
      : <Card title="Collection preview">
        <h3>{preview.title}</h3>
        <p>Draft · Version {preview.draftVersion}</p>
        <p>Due date (IST) {preview.dueDate}</p>
        <p>Amount per participant {formatInr(preview.amountPaise)}</p>
        <p>Selected participants {preview.participantCount}</p>
        <p>Projected total <strong>{formatInr(preview.projectedExpectedPaise)}</strong></p>
        {preview.validationIssues.map(issue => <ErrorState key={issue.code}>{issue.message}</ErrorState>)}
        {preview.participants.length === 0 ? <p>No selected participants.</p> : <ul>
          {preview.participants.map(member => <li key={member.id}>{member.name}{!member.currentGroupMember && ' (removed from group)'}</li>)}
        </ul>}
        {activationError && <ErrorState>{activationError}</ErrorState>}
        {confirming ? <fieldset disabled={activating}>
          <legend>Confirm activation</legend>
          <p>Issue {preview.participantCount} {preview.participantCount === 1 ? 'obligation' : 'obligations'} totaling {formatInr(preview.projectedExpectedPaise)}. Collection terms and selected participants will be fixed.</p>
          <Button onClick={() => void activate()}>{activating ? 'Activating…' : uncertain ? 'Check activation outcome' : 'Confirm activation'}</Button>
          {!uncertain && <Button onClick={() => { setConfirming(false); setActivationError(''); }}>Cancel activation</Button>}
        </fieldset> : <Button disabled={!preview.canActivate || needsReview} onClick={() => setConfirming(true)}>Activate collection</Button>}
        <Button disabled={confirming || activating || uncertain} onClick={() => setEditing(true)}>Edit draft</Button>
        <Button disabled={confirming || activating || uncertain} onClick={refresh}>Refresh preview</Button>
      </Card>)}
  </section>;
}

function FinancialTotals({ totals }: { totals: Totals }) {
  return <>
    <div className="financial-grid">
      {([['Expected', totals.expectedPaise], ['Collected', totals.collectedPaise], ['Outstanding', totals.outstandingPaise],
        ['Overdue', totals.overduePaise], ['Cancelled', totals.cancelledPaise]]).map(([label, amount]) =>
        <div className="financial-metric" key={label}><span>{label}</span><strong>{formatInr(amount)}</strong></div>)}
    </div>
    <p>Completion <strong>{totals.completionPercentDisplay === null ? 'N/A — No active obligations' : totals.completionPercentDisplay + '%'}</strong></p>
    {totals.completionPercentDisplay !== null && <progress aria-label="Collection completion" max="100" value={totals.completionPercentDisplay} />}
  </>;
}

function ActivatedDashboard({ client, collection, collectorId }: { client: Client; collection: Activated; collectorId: string }) {
  const [report, setReport] = useState<Reconciliation>();
  const [obligations, setObligations] = useState<ObligationPage>();
  const [detail, setDetail] = useState<ObligationDetail>();
  const [selected, setSelected] = useState<string>();
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState('');
  const [retry, setRetry] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      if (selected) {
        const data = await client.getObligation(selected, controller.signal);
        if (data.collectionId !== collection.id) throw new Error('Unexpected collection');
        if (!controller.signal.aborted) setDetail(data);
      } else {
        const [summary, items] = await Promise.all([client.getReconciliation(collection.id, controller.signal),
          client.listObligations(collection.id, page, status, controller.signal)]);
        if (!controller.signal.aborted) { setReport(summary); setObligations(items); }
      }
    }
    void load().catch(failure => { if (!controller.signal.aborted) setError(message(failure)); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [client, collection.id, page, status, selected, retry]);
  function reload() { setLoading(true); setError(''); }
  return <Card title={collection.title}>
    <Button onClick={() => { reload(); setRetry(value => value + 1); }}>Refresh financial details</Button>
    <p>Activated · Due date (IST) {collection.dueDate} · {collection.selectedParticipantCount} obligations issued</p>
    {selected && <Button onClick={() => { reload(); setSelected(undefined); setDetail(undefined); }}>Back to obligations</Button>}
    {error && <ErrorState>{error} <Button onClick={() => { reload(); setRetry(value => value + 1); }}>Retry</Button></ErrorState>}
    {loading && <Loading>Loading financial details…</Loading>}
    {!loading && !error && (selected ? detail && <section>
      <h3>{detail.participantNameAtIssue}</h3>
      <p>Obligation {detail.id} · {detail.status}</p>
      <p>Amount {formatInr(detail.amountPaise)} · Due date (IST) {detail.dueDate}</p>
      <p>Issued {detail.issuedAt}</p>
      {detail.cancellation && <p>Cancelled {detail.cancellation.cancelledAt} by collector {detail.cancellation.cancelledBy} · {detail.cancellation.reason}</p>}
      <h3>Active payment</h3>
      {detail.activePayment ? <div>
        <p>{paymentChannelLabel(detail.activePayment.channel)} · {formatInr(detail.activePayment.amountPaise)}</p>
        <p>Recorded {detail.activePayment.recordedAt}</p>
        {detail.activePayment.paymentDate && <p>Payment date (IST) {detail.activePayment.paymentDate}</p>}
        {(detail.activePayment.externalUpiReference || detail.activePayment.simulatedReference) && <p>Reference {detail.activePayment.externalUpiReference || detail.activePayment.simulatedReference}</p>}
      </div> : <p>No active payment.</p>}
      <AttemptHistory key={`attempts-${detail.id}`} client={client} obligationId={detail.id} latestNumber={detail.latestAttempt?.attemptNumber} />
      <ManualPaymentPanel key={`manual-${detail.id}`} client={client} detail={detail} collectorId={collectorId}
        refresh={async (signal) => {
          const current = await client.getObligation(detail.id, signal);
          signal.throwIfAborted();
          if (current.collectionId !== collection.id) throw new Error('Unexpected collection');
          setDetail(current);
          const summary = await client.getReconciliation(collection.id, signal);
          signal.throwIfAborted();
          setReport(summary);
        }} />
      {(detail.status === 'OUTSTANDING' || detail.status === 'OVERDUE') &&
        <ReminderPanel key={`reminder-${detail.id}`} client={client} obligationId={detail.id} />}
      <PaymentLinkPanel key={`link-${detail.id}`} client={client} obligationId={detail.id}
        payable={detail.status === 'OUTSTANDING' || detail.status === 'OVERDUE'} />
    </section> : <>
      {report && <><p>Business date (IST) {report.businessDate}</p><FinancialTotals totals={report.totals} />
        <p>{report.obligationCounts.paid} paid · {report.obligationCounts.outstanding} outstanding · {report.obligationCounts.overdue} overdue · {report.obligationCounts.cancelled} cancelled</p></>}
      <div className="field"><label htmlFor="obligation-filter">Obligation status</label>
        <select id="obligation-filter" value={status} onChange={event => { reload(); setStatus(event.target.value); setPage(0); }}>
          <option value="">All statuses</option>{['PAID','OUTSTANDING','OVERDUE','CANCELLED'].map(value => <option key={value} value={value}>{value}</option>)}
        </select>
      </div>
      {obligations?.items.length === 0 && <p>No obligations match this filter.</p>}
      {obligations?.items.map(item => <div className="obligation-row" key={item.id}>
        <div><strong>{item.participantNameAtIssue}</strong><p>{item.status} · {formatInr(item.amountPaise)}</p></div>
        <Button onClick={() => { reload(); setSelected(item.id); }}>View {item.participantNameAtIssue}</Button>
      </div>)}
      {obligations && <Pager data={obligations} label="Obligation pages" onPage={next => { reload(); setPage(next); }} />}
    </>)}
  </Card>;
}
