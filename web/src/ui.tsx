import type { ReactNode } from 'react';

export function Feedback({ loading, error, empty, children }: {
  loading: boolean; error?: string; empty: boolean; children: ReactNode;
}) {
  if (error) return <p className="feedback error" role="alert">{error}</p>;
  if (empty) return <p className="feedback" role="status">{loading ? 'Loading…' : 'No records found.'}</p>;
  return <>{children}</>;
}

export function Pager({ offset, hasNext, onChange }: {
  offset: number; hasNext: boolean; onChange: (offset: number) => void;
}) {
  return <div className="pager">
    <button type="button" disabled={!offset} onClick={() => onChange(offset - 50)}>Previous</button>
    <span>Page {offset / 50 + 1}</span>
    <button type="button" disabled={!hasNext} onClick={() => onChange(offset + 50)}>Next</button>
  </div>;
}

export function Status({ value }: { value: string }) {
  return <span className={'status ' + value.toLowerCase()}>{value.replaceAll('_', ' ')}</span>;
}

export const percent = (value: number | null) => value === null ? 'None' : new Intl.NumberFormat('en', {
  style: 'percent', maximumFractionDigits: 1,
}).format(value);
