import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';

function App() {
  return (
    <div className="app-shell">
      <header className="site-header">
        <a className="brand" href="/" aria-label="Anvaya home">Anvaya<span>.</span></a>
      </header>
      <main id="main-content">
        <section className="welcome" aria-labelledby="welcome-title">
          <div className="rule" aria-hidden="true" />
          <h1 id="welcome-title">Collections, made clearer.</h1>
          <p>Manage recurring and one-time collections with a reusable roster and a clear record of what is due.</p>
          <p className="status">Engineering preview · Collection features are under development.</p>
        </section>
      </main>
      <footer>Anvaya</footer>
    </div>
  );
}

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
