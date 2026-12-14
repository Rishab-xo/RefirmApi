'use client';

import { useEffect, useRef, useState, type RefObject } from 'react';

/** Smallest view scale: below this, court text gets too small to proofread on screen. */
export const MIN_CANVAS_ZOOM = 0.6;

/** Must match the breakpoint in editor-canvas.css where the sheet switches to a fluid width. */
const FLUID_PAGE_QUERY = '(max-width: 1024px)';

/**
 * The page's own width, independent of the zoom applied to it: the paper width PaginationPlus
 * sets (`--rm-page-width`), or the max-width of the continuous (unpaginated) view.
 */
function intrinsicPageWidth(page: HTMLElement): number {
  const style = getComputedStyle(page);
  const paper = parseFloat(style.getPropertyValue('--rm-page-width'));
  if (!page.hasAttribute('rm-pagination-disabled') && paper > 0) return paper;
  const maxWidth = parseFloat(style.maxWidth);
  return maxWidth > 0 ? maxWidth : 0;
}

/**
 * The on-screen scale that fits a page of `pageWidth` into `availableWidth`: never above 1
 * (pages are not blown up), never below {@link MIN_CANVAS_ZOOM}, rounded to whole percent so
 * sub-pixel resizes do not re-render.
 */
export function computeFitZoom(availableWidth: number, pageWidth: number): number {
  if (!(availableWidth > 0) || !(pageWidth > 0)) return 1;
  const fit = Math.min(1, availableWidth / pageWidth);
  return Math.max(MIN_CANVAS_ZOOM, Math.floor(fit * 100) / 100);
}

/**
 * Scales the paper sheet down (CSS `zoom` on the sheet host) so a full A4/Legal page fits the
 * canvas column instead of being clipped or scrolling sideways when the chat and side panels are
 * open. Purely visual: the document's pt sizes, pagination and exports are unchanged.
 *
 * @param scrollRef the scrolling canvas column (its content box is the space available)
 * @param hostRef the element the zoom is applied to; its `.ProseMirror` child is the page
 * @param remeasureKey anything that changes the page (editor instance, page size)
 */
export function useFitToWidthZoom(
  scrollRef: RefObject<HTMLElement | null>,
  hostRef: RefObject<HTMLElement | null>,
  remeasureKey: unknown,
): number {
  const [zoom, setZoom] = useState(1);
  const zoomRef = useRef(1);

  useEffect(() => {
    const scroll = scrollRef.current;
    const host = hostRef.current;
    if (!scroll || !host) return;

    const measure = () => {
      const page = host.querySelector<HTMLElement>('.ProseMirror');
      if (!page) return;
      const style = getComputedStyle(scroll);
      const available =
        scroll.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
      const next = window.matchMedia(FLUID_PAGE_QUERY).matches
        ? 1 // the page is already fluid (editor-canvas.css), so it always fits
        : computeFitZoom(available, intrinsicPageWidth(page));
      if (next !== zoomRef.current) {
        zoomRef.current = next;
        setZoom(next);
      }
    };

    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(scroll);
    const page = host.querySelector<HTMLElement>('.ProseMirror');
    if (page) observer.observe(page);
    return () => observer.disconnect();
  }, [scrollRef, hostRef, remeasureKey]);

  return zoom;
}
