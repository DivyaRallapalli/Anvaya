import { createRoot } from 'react-dom/client';
import { useState } from 'react';
import { AppShell, Button, Card, ErrorState, Field, Loading } from '../../src/ui';
import { collectorClient, ApiError } from '../../src/api';
import '../../src/styles.css';

function Fixture() {
  const [state, setState] = useState('idle');
  const [validation, setValidation] = useState('');
  const request = collectorClient({ onSessionExpired: () => setState('expired'), csrf: () => 'fixture-csrf' });
  async function submit() {
    setState('loading');
    setValidation('');
    try {
      await request('/api/v1/fixture', { method: 'POST', body: { value: 'fixture' }, decode: value => {
        if (typeof value !== 'object' || value === null || !('result' in value) || value.result !== 'ok') {
          throw new Error('Invalid fixture response');
        }
        return value.result;
      } });
      setState('complete');
    } catch (error) {
      if (error instanceof ApiError && error.problem?.code === 'AUTHENTICATION_REQUIRED') return;
      if (error instanceof ApiError) setValidation(error.problem?.errors[0]?.message ?? '');
      setState('error');
    }
  }
  return <AppShell><Card title="Test form">
    <Field label="Name" hint="Required" error={validation} />
    <Button onClick={() => void submit()} disabled={state === 'loading'}>Submit</Button>
    {state === 'loading' && <Loading />}
    {state === 'error' && <ErrorState>Request failed</ErrorState>}
    {state === 'expired' && <ErrorState>Session expired</ErrorState>}
    {state === 'complete' && <p role="status">Complete</p>}
  </Card></AppShell>;
}

createRoot(document.getElementById('root')!).render(<Fixture />);
