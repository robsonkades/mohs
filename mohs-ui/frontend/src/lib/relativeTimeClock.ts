interface RelativeTimeClockEnvironment {
  now: () => number;
  isVisible: () => boolean;
  everySecond: (callback: () => void) => () => void;
  onVisibilityChange: (callback: () => void) => () => void;
}

/** One clock for every relative label; no timer remains after its last reader leaves. */
export function createRelativeTimeClock(environment: RelativeTimeClockEnvironment) {
  const listeners = new Set<() => void>();
  let snapshot = 0;
  let stopTimer: (() => void) | undefined;
  let stopVisibility: (() => void) | undefined;

  function tick() {
    const next = Math.floor(environment.now() / 1000);
    if (next === snapshot) return;
    snapshot = next;
    listeners.forEach((listener) => listener());
  }

  function syncVisibility() {
    if (!environment.isVisible()) {
      stopTimer?.();
      stopTimer = undefined;
      return;
    }
    tick(); // Returning to the tab immediately accounts for the time spent away.
    stopTimer ??= environment.everySecond(tick);
  }

  return {
    getSnapshot: () => snapshot,
    subscribe(listener: () => void): () => void {
      listeners.add(listener);
      if (listeners.size === 1) {
        stopVisibility = environment.onVisibilityChange(syncVisibility);
        syncVisibility();
      }
      return () => {
        listeners.delete(listener);
        if (listeners.size === 0) {
          stopTimer?.();
          stopTimer = undefined;
          stopVisibility?.();
          stopVisibility = undefined;
        }
      };
    },
  };
}

export const relativeTimeClock = createRelativeTimeClock({
  now: () => Date.now(),
  isVisible: () => document.visibilityState !== "hidden",
  everySecond: (callback) => {
    const timer = window.setInterval(callback, 1000);
    return () => window.clearInterval(timer);
  },
  onVisibilityChange: (callback) => {
    document.addEventListener("visibilitychange", callback);
    return () => document.removeEventListener("visibilitychange", callback);
  },
});
