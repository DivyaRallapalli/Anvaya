import { StrictMode, useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';
import { AppShell, Button, ErrorState, Field, Loading, Status } from './ui';
import { GuestPaymentPage, guestCredential } from './GuestPaymentPage';
import { CollectionDirectory } from './CollectionDirectory';
import { clearActivationRecovery } from './collections';
import { GroupDirectory } from './GroupDirectory';
import { ParticipantDirectory } from './ParticipantDirectory';
import { ApiError } from './api';
import { authClient } from './auth';
import type { Account } from './auth';

type Mode = 'register' | 'sign-in' | 'workspace';
function currentMode(): Mode {
  if (window.location.pathname === '/register') return 'register';
  if (window.location.pathname === '/workspace') return 'workspace';
  return 'sign-in';
}

function errorMessage(failure: unknown): string {
  if (!(failure instanceof ApiError)) return 'Something went wrong. Please try again.';
  switch (failure.problem?.code) {
    case 'INVALID_CREDENTIALS': return 'The email or password is incorrect.';
    case 'EMAIL_ALREADY_REGISTERED': return 'An account already exists for this email. You can sign in instead.';
    case 'PASSWORD_POLICY_VIOLATION': return 'Choose a password of 15–128 characters that is not commonly used.';
    case 'VALIDATION_FAILED': return 'Check the highlighted fields and try again.';
    case 'RATE_LIMIT_EXCEEDED': return 'Too many requests. Please wait before trying again.';
    case 'CSRF_INVALID': return 'Your security token has changed. Please submit again.';
    case 'AUTHENTICATION_REQUIRED': return 'Your session has ended. Sign in to continue.';
    case 'COMMAND_OUTCOME_UNKNOWN': return 'The result is uncertain. Check whether you can sign in before creating another account.';
    default: return failure.kind === 'network' ? 'Connection lost. Check your connection and account state before trying again.' : 'The request could not be completed. Please try again.';
  }
}

function WorkspaceRoster({ client, collectorId }: { client: ReturnType<typeof authClient>; collectorId: string }) {
  const [section, setSection] = useState<'participants' | 'groups' | 'collections'>('participants');
  return <>
    <nav className="participant-pagination" aria-label="Workspace sections">
      <Button aria-pressed={section === 'participants'} onClick={() => setSection('participants')}>Participants</Button>
      <Button aria-pressed={section === 'groups'} onClick={() => setSection('groups')}>Groups</Button>
      <Button aria-pressed={section === 'collections'} onClick={() => setSection('collections')}>Collections</Button>
    </nav>
    {section === 'participants' ? <ParticipantDirectory client={client} /> : section === 'groups' ? <GroupDirectory client={client} /> : <CollectionDirectory client={client} collectorId={collectorId} />}
  </>;
}

function App() {
  const [mode, setMode] = useState<Mode>(currentMode);
  const [account, setAccount] = useState<Account | null>(null);
  const [checking, setChecking] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [issues, setIssues] = useState<Record<string, string>>({});
  const [email, setEmail] = useState('');
  const [checkFailed, setCheckFailed] = useState(false);
  const [client] = useState(() => authClient(() => {
    setAccount(null);
    if (currentMode() === 'workspace') {
      window.history.replaceState(null, '', '/sign-in');
      setMode('sign-in');
      setNotice('Your session has ended. Sign in to continue.');
    }
  }));
  const pending = useRef(false);
  const heading = useRef<HTMLHeadingElement>(null);

  function navigate(next: Mode) {
    window.history.replaceState(null, '', `/${next}`);
    setMode(next);
    setIssues({});
  }

  useEffect(() => {
    const controller = new AbortController();
    client.me(controller.signal).then(value => {
      setAccount(value);
      window.history.replaceState(null, '', '/workspace');
      setMode('workspace');
    }).catch(failure => {
      if (controller.signal.aborted) return;
      if (failure instanceof ApiError && failure.problem?.code === 'AUTHENTICATION_REQUIRED') {
        if (currentMode() === 'workspace') {
          setNotice('Your session has ended. Sign in to continue.');
          window.history.replaceState(null, '', '/sign-in');
          setMode('sign-in');
        }
      } else { setError(errorMessage(failure)); setCheckFailed(true); }
    }).finally(() => { if (!controller.signal.aborted) setChecking(false); });
    return () => controller.abort();
  }, [client]);

  // Revalidate a previously displayed workspace when the user returns to the tab.
  useEffect(() => {
    if (!account) return;
    const controller = new AbortController();
    const recheck = () => {
      if (document.visibilityState !== 'visible' || pending.current) return;
      void client.me(controller.signal).then(value => {
        if (!controller.signal.aborted) setAccount(value);
      }).catch(failure => {
        if (controller.signal.aborted) return;
        if (failure instanceof ApiError && failure.problem?.code === 'AUTHENTICATION_REQUIRED') {
          window.history.replaceState(null, '', '/sign-in');
          setMode('sign-in');
          setNotice('Your session has ended. Sign in to continue.');
        } else setError(errorMessage(failure));
      });
    };
    document.addEventListener('visibilitychange', recheck);
    window.addEventListener('pageshow', recheck);
    return () => {
      controller.abort();
      document.removeEventListener('visibilitychange', recheck);
      window.removeEventListener('pageshow', recheck);
    };
  }, [account, client]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current) return;
    const form = event.currentTarget;
    const data = new FormData(form);
    const submittedEmail = String(data.get('email') ?? '');
    const password = String(data.get('password') ?? '');
    const displayName = String(data.get('displayName') ?? '');
    setEmail(submittedEmail);
    setError(''); setNotice(''); setIssues({});
    pending.current = true; setBusy(true);
    try {
      if (mode === 'register') {
        const created = await client.register({ displayName, email: submittedEmail, password });
        setEmail(created.email);
        navigate('sign-in');
        setNotice('Account created. Sign in to open your workspace.');
      } else {
        const signedIn = await client.signIn({ email: submittedEmail, password });
        setAccount(signedIn);
        setEmail('');
        navigate('workspace');
        try { await client.refresh(); } catch { client.clear(); }
      }
      heading.current?.focus();
    } catch (failure) {
      client.clear();
      setError(errorMessage(failure));
      if (failure instanceof ApiError) setIssues(Object.fromEntries((failure.problem?.errors ?? []).map(issue => [issue.field, issue.message])));
    } finally {
      const passwordField = form.elements.namedItem('password');
      if (passwordField instanceof HTMLInputElement) passwordField.value = '';
      pending.current = false; setBusy(false);
    }
  }

  async function signOut() {
    if (pending.current) return;
    pending.current = true; setBusy(true); setError('');
    try {
      await client.signOut();
      clearActivationRecovery();
      setAccount(null);
      navigate('sign-in');
      setNotice('You have signed out.');
      try { await client.refresh(); } catch { client.clear(); }
    } catch (failure) {
      if (failure instanceof ApiError && failure.problem?.code === 'AUTHENTICATION_REQUIRED') {
        clearActivationRecovery();
        setAccount(null); navigate('sign-in'); setNotice('Your session has ended. Sign in to continue.');
      } else setError(errorMessage(failure));
    } finally { pending.current = false; setBusy(false); }
  }

  if (checking) return <AppShell><Loading>Checking your session…</Loading></AppShell>;
  if (checkFailed) return <AppShell><section className="welcome"><h1>Collections, made clearer.</h1><ErrorState>{error}</ErrorState><p><Button onClick={() => window.location.reload()}>Retry connection</Button></p></section></AppShell>;
  if (account && mode === 'workspace') return <AppShell>
    <section className="workspace" aria-labelledby="workspace-title">
      <div className="rule" aria-hidden="true" />
      <h1 id="workspace-title" ref={heading} tabIndex={-1}>Your workspace</h1>
      <p>Welcome, {account.displayName}.</p>
      <div className="card account-card"><h2>Collector account</h2><p className="account-email">{account.email}</p>
        <Button disabled={busy} onClick={() => void signOut()}>{busy ? 'Signing out…' : 'Sign out'}</Button>
      </div>
      {error && <ErrorState>{error}</ErrorState>}
      <WorkspaceRoster key={account.id} client={client} collectorId={account.id} />
    </section>
  </AppShell>;
  const registration = mode === 'register';
  return <AppShell>
    <div className="auth-layout">
      <section className="welcome" aria-labelledby="welcome-title">
        <div className="rule" aria-hidden="true" />
        <h1 id="welcome-title">Collections, made clearer.</h1>
        <p>Manage recurring and one-time collections with a reusable roster and a clear record of what is due.</p>
      </section>
      <section className="auth-panel" aria-labelledby="auth-title">
        <h2 id="auth-title" ref={heading} tabIndex={-1}>{registration ? 'Create your account' : 'Sign in to Anvaya'}</h2>
        {notice && <Status>{notice}</Status>}
        {error && <ErrorState>{error}</ErrorState>}
        <form onSubmit={submit} key={registration ? 'registration' : 'sign-in'}>
          {registration && <Field label="Display name" name="displayName" autoComplete="name" required error={issues.displayName} />}
          <Field label="Email" name="email" type="text" inputMode="email" autoComplete="username" required
            autoCapitalize="none" spellCheck={false} value={email} onChange={event => setEmail(event.target.value)} error={issues.email} />
          <Field label="Password" name="password" type="password" autoComplete={registration ? 'new-password' : 'current-password'} required
            hint={registration ? 'Use 15–128 characters. Passphrases, spaces and Unicode are welcome.' : undefined} error={issues.password} />
          <Button type="submit" disabled={busy}>{busy ? 'Please wait…' : registration ? 'Create account' : 'Sign in'}</Button>
          {busy && <Loading>Submitting…</Loading>}
        </form>
        <p className="auth-switch">{registration ? 'Already registered?' : 'New to Anvaya?'}{' '}
          <a href={registration ? '/sign-in' : '/register'}>{registration ? 'Sign in' : 'Create an account'}</a>
        </p>
      </section>
    </div>
  </AppShell>;
}

const payerCredential = window.location.pathname === '/pay' ? guestCredential() : null;
createRoot(document.getElementById('root')!).render(
  payerCredential ? <GuestPaymentPage credential={payerCredential} /> : <StrictMode><App /></StrictMode>);
