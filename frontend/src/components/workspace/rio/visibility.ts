// Visible instances have priority. A paused instance keeps its pose unless
// another visible avatar needs its slot. Transcript sprites never register.
type State = 'active' | 'paused' | 'fallback';
interface View {
  visible: boolean;
  state: State;
  change: (state: State) => void;
}

const views = new Set<View>();
const maxContexts = 2;

function updateViews() {
  const selected = new Set([...views].filter((view) => view.visible && view.state !== 'fallback'));
  for (const view of views) {
    if (selected.size < maxContexts && view.visible) selected.add(view);
  }
  for (const view of views) {
    if (selected.size < maxContexts && view.state !== 'fallback') selected.add(view);
  }
  // Release evicted contexts before starting any new ones.
  for (const view of views) {
    if (!selected.has(view) && view.state !== 'fallback') {
      view.state = 'fallback';
      view.change('fallback');
    }
  }
  for (const view of selected) {
    const next = view.visible && !document.hidden ? 'active' : 'paused';
    if (view.state === next || (next === 'paused' && view.state === 'fallback')) continue;
    view.state = next;
    view.change(next);
  }
}

export function observeRio(element: HTMLElement, change: View['change']) {
  const view: View = { visible: false, state: 'fallback', change };
  const media = matchMedia('(prefers-reduced-motion: reduce)');
  let inView = false;
  let closed = false;
  function refresh() {
    if (closed) return;
    view.visible = inView && !media.matches;
    if (media.matches && view.state !== 'fallback') {
      view.state = 'fallback';
      change('fallback');
    }
    updateViews();
  }
  const observer = new IntersectionObserver(
    (entries) => {
      const entry = entries.at(-1);
      inView = Boolean(
        entry?.isIntersecting && entry.intersectionRect.width && entry.intersectionRect.height,
      );
      refresh();
    },
    { threshold: [0, 0.001] },
  );
  views.add(view);
  observer.observe(element);
  document.addEventListener('visibilitychange', updateViews);
  media.addEventListener('change', refresh);
  return () => {
    closed = true;
    observer.disconnect();
    media.removeEventListener('change', refresh);
    views.delete(view);
    if (!views.size) document.removeEventListener('visibilitychange', updateViews);
    updateViews();
  };
}
