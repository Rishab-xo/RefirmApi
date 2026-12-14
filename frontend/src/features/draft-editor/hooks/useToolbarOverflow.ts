'use client';

import { useCallback, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { countVisibleToolbarGroups } from '../lib/toolbarOverflow';

/** Marks a collapsible group inside the toolbar; the value is the group's index. */
export const TOOLBAR_GROUP_ATTRIBUTE = 'data-toolbar-group';

/**
 * Fits a single-row toolbar to its width: groups that do not fit collapse, from the right, into
 * the overflow (⋯) menu instead of the row scrolling sideways. Each group element carries
 * {@link TOOLBAR_GROUP_ATTRIBUTE}; its width is remembered while it is shown, so a collapsed
 * group comes back as soon as there is room for it again.
 *
 * @param toolbarRef the toolbar row (its content box is the space available)
 * @param reservedRef an element that always stays on the row, such as the ⋯ button
 * @param groupCount how many collapsible groups the toolbar has
 * @param minVisible leading groups that never collapse
 * @returns how many leading groups to render on the row
 */
export function useToolbarOverflow(
  toolbarRef: RefObject<HTMLElement | null>,
  reservedRef: RefObject<HTMLElement | null>,
  groupCount: number,
  minVisible: number,
): number {
  const [visibleCount, setVisibleCount] = useState(groupCount);
  const widthsRef = useRef<number[]>([]);

  const measure = useCallback(() => {
    const toolbar = toolbarRef.current;
    if (!toolbar) return;
    const style = getComputedStyle(toolbar);
    const gap = parseFloat(style.columnGap) || 0;
    toolbar.querySelectorAll<HTMLElement>(`[${TOOLBAR_GROUP_ATTRIBUTE}]`).forEach((group) => {
      const index = Number(group.getAttribute(TOOLBAR_GROUP_ATTRIBUTE));
      if (Number.isInteger(index) && index >= 0) widthsRef.current[index] = group.offsetWidth + gap;
    });
    const available =
      toolbar.clientWidth -
      (parseFloat(style.paddingLeft) || 0) -
      (parseFloat(style.paddingRight) || 0) -
      (reservedRef.current?.offsetWidth ?? 0) -
      // the gaps before the flexible spacer and the reserved element
      2 * gap;
    const widths = Array.from({ length: groupCount }, (_, index) => widthsRef.current[index] ?? 0);
    const next = countVisibleToolbarGroups(available, widths, minVisible);
    setVisibleCount((current) => (current === next ? current : next));
  }, [toolbarRef, reservedRef, groupCount, minVisible]);

  // Re-measure after every change of the visible set, so newly shown groups record their width.
  useLayoutEffect(() => {
    measure();
  }, [measure, visibleCount]);

  useLayoutEffect(() => {
    const toolbar = toolbarRef.current;
    if (!toolbar) return;
    const observer = new ResizeObserver(measure);
    observer.observe(toolbar);
    return () => observer.disconnect();
  }, [toolbarRef, measure]);

  return visibleCount;
}
