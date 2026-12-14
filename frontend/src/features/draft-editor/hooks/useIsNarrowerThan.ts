'use client';

import { useLayoutEffect, useState, type RefObject } from 'react';

/**
 * Whether the element is currently narrower than `width` CSS pixels, tracked with a
 * ResizeObserver. Follows the element's own width (like a container query) rather than the
 * window's, for decisions CSS cannot make alone, such as moving controls into a menu.
 * False until the element has been measured.
 */
export function useIsNarrowerThan(ref: RefObject<HTMLElement | null>, width: number): boolean {
  const [narrow, setNarrow] = useState(false);

  useLayoutEffect(() => {
    const element = ref.current;
    if (!element) return;
    const measure = () => {
      const current = element.getBoundingClientRect().width;
      setNarrow(current > 0 && current < width);
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [ref, width]);

  return narrow;
}
