'use client';

/**
 * Last-resort boundary for errors in the root layout. It replaces the whole
 * document, so styles are inline and no app components are used.
 */
export default function GlobalError({ retry }: { error: unknown; retry: () => void }) {
  return (
    <html lang="en">
      <body
        style={{
          margin: 0,
          minHeight: '100vh',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          fontFamily: 'system-ui, -apple-system, Segoe UI, Roboto, sans-serif',
          background: '#F3F2EF',
          color: '#111110',
        }}
      >
        <title>Something went wrong · Refirm</title>
        <div role="alert" style={{ textAlign: 'center', maxWidth: 420, padding: 24 }}>
          <h1 style={{ fontSize: '1.35rem', marginBottom: 8 }}>Something went wrong</h1>
          <p style={{ color: '#3A3A3A', marginBottom: 24 }}>
            Refirm could not load. Please try again in a moment.
          </p>
          <button
            type="button"
            onClick={() => retry()}
            style={{
              background: '#111110',
              color: '#FFFFFF',
              border: 'none',
              borderRadius: 9999,
              padding: '9px 20px',
              fontWeight: 600,
              cursor: 'pointer',
            }}
          >
            Try again
          </button>
        </div>
      </body>
    </html>
  );
}
