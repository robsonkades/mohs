function nanosWithinMillisecond(instant: string): number {
  const fraction = /\.(\d+)/.exec(instant)?.[1] ?? "";
  return Number(fraction.padEnd(9, "0").slice(3, 9));
}

/** Subtract whole milliseconds before adding the precision discarded by Date.parse. */
export function elapsedMilliseconds(start: string, end: string): number {
  const wholeMilliseconds = Date.parse(end) - Date.parse(start);
  const remainingNanos = nanosWithinMillisecond(end) - nanosWithinMillisecond(start);
  return (wholeMilliseconds * 1_000_000 + remainingNanos) / 1_000_000;
}
