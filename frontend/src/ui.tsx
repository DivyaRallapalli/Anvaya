import { useId } from 'react';
import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode } from 'react';

export function AppShell({ children }: { children: ReactNode }) {
  return <div className="app-shell">
    <header className="site-header"><nav aria-label="Main navigation"><a className="brand" href="/" aria-label="Anvaya home">Anvaya<span>.</span></a></nav></header>
    <main id="main-content">{children}</main>
    <footer>Anvaya</footer>
  </div>;
}

export function Button({ children, type = 'button', ...props }: ButtonHTMLAttributes<HTMLButtonElement>) {
  return <button type={type} {...props}>{children}</button>;
}

export function Field({ label, error, hint, id, ...props }: InputHTMLAttributes<HTMLInputElement> & {
  label: string; error?: string; hint?: string;
}) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  return <div className="field">
    <label htmlFor={inputId}>{label}</label>
    <input {...props} id={inputId} aria-invalid={error ? true : undefined}
      aria-describedby={[hint && `${inputId}-hint`, error && `${inputId}-error`].filter(Boolean).join(' ') || undefined} />
    {hint && <small id={`${inputId}-hint`}>{hint}</small>}
    {error && <small className="field-error" id={`${inputId}-error`}>{error}</small>}
  </div>;
}

export function Status({ children }: { children: ReactNode }) {
  return <p className="status" role="status">{children}</p>;
}

export function Loading({ children = 'Loading…' }: { children?: ReactNode }) {
  return <div role="status" aria-live="polite">{children}</div>;
}

export function ErrorState({ children }: { children: ReactNode }) {
  return <div className="error-state" role="alert">{children}</div>;
}

export function Card({ title, children }: { title: string; children: ReactNode }) {
  return <section className="card"><h2>{title}</h2>{children}</section>;
}

export function EmptyState({ title, children }: { title: string; children: ReactNode }) {
  return <Card title={title}>{children}</Card>;
}
