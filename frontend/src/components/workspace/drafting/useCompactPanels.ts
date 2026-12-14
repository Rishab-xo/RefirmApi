'use client';

import { useCallback, useEffect, useState, type RefObject } from 'react';

/** The draft editor's side panels, which become slide-over drawers below the `xl` breakpoint. */
export type CompactPanel = 'chat' | 'details';

/**
 * Below Tailwind's `xl` (1280px) the chat and the Fields / Authorities / Health panel no longer
 * sit beside the page; they slide over it. Keep in step with the `max-xl:` / `xl:` classes in
 * DraftEditor.
 */
export const COMPACT_LAYOUT_QUERY = '(max-width: 1279.98px)';

export function isCompactLayout(): boolean {
  return typeof window !== 'undefined' && window.matchMedia(COMPACT_LAYOUT_QUERY).matches;
}

/**
 * Open / close state for the draft editor's slide-over panels on narrow screens. At most one
 * panel is open. Escape closes it (unless a modal dialog above it handles the key), focus moves
 * into the panel when it opens, and widening the window past `xl` closes it so a stale drawer
 * never reappears when the window narrows again.
 */
export function useCompactPanels(
  chatRef: RefObject<HTMLElement | null>,
  detailsRef: RefObject<HTMLElement | null>,
) {
  const [openPanel, setOpenPanel] = useState<CompactPanel | null>(null);

  useEffect(() => {
    const query = window.matchMedia(COMPACT_LAYOUT_QUERY);
    const onChange = () => {
      if (!query.matches) setOpenPanel(null);
    };
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, []);

  useEffect(() => {
    if (!openPanel) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented) return;
      // A dialog or menu opened from inside the panel closes first.
      if (document.querySelector('dialog[open]')) return;
      setOpenPanel(null);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [openPanel]);

  useEffect(() => {
    if (!openPanel) return;
    const panel = (openPanel === 'chat' ? chatRef : detailsRef).current;
    if (!panel) return;
    // The panel is still `visibility: hidden` until its slide-in starts, and a hidden element
    // cannot take focus, so retry once the transition has run (or right away without one).
    const focusPanel = () => {
      if (!panel.contains(document.activeElement)) panel.focus({ preventScroll: true });
    };
    focusPanel();
    panel.addEventListener('transitionend', focusPanel, { once: true });
    const fallback = window.setTimeout(focusPanel, 300);
    return () => {
      panel.removeEventListener('transitionend', focusPanel);
      window.clearTimeout(fallback);
    };
  }, [openPanel, chatRef, detailsRef]);

  /** Opens `panel` only on narrow screens; on wide screens the panels are already in view. */
  const show = useCallback((panel: CompactPanel) => {
    if (isCompactLayout()) setOpenPanel(panel);
  }, []);
  const toggle = useCallback((panel: CompactPanel) => {
    setOpenPanel((current) => (current === panel ? null : panel));
  }, []);
  const close = useCallback(() => setOpenPanel(null), []);

  return { openPanel, show, toggle, close };
}
