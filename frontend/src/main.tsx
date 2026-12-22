import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';
import { AppShell, Status } from './ui';

function App() {
  return (
    <AppShell>
      <section className="welcome" aria-labelledby="welcome-title">
        <div className="rule" aria-hidden="true" />
        <h1 id="welcome-title">Collections, made clearer.</h1>
        <p>Manage recurring and one-time collections with a reusable roster and a clear record of what is due.</p>
        <Status>Engineering preview · Collection features are under development.</Status>
      </section>
    </AppShell>
  );
}

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
