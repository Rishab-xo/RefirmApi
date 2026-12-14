/**
 * How many leading toolbar groups fit in `availableWidth` pixels when groups are laid out in
 * order with the given widths. Groups collapse from the end (the rightmost goes into the
 * overflow menu first), but the first `minVisible` groups always stay on the bar.
 *
 * A width that is unknown or not positive (not yet measured) counts as fitting, so the first
 * render shows every group and measures it.
 */
export function countVisibleToolbarGroups(
  availableWidth: number,
  groupWidths: readonly number[],
  minVisible = 0,
): number {
  if (!(availableWidth > 0)) return groupWidths.length;
  const floor = Math.min(Math.max(0, minVisible), groupWidths.length);
  let used = 0;
  for (let index = 0; index < groupWidths.length; index += 1) {
    const width = groupWidths[index] ?? 0;
    used += width > 0 ? width : 0;
    if (used > availableWidth) return Math.max(floor, index);
  }
  return groupWidths.length;
}
