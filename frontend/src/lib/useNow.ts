// A hook that returns the current time and re-renders the component every 30 seconds, so texts
// such as "resets in 3 h 12 min" keep counting without reloading data.
import { useEffect, useState } from "react";

const TICK_MS = 30 * 1000;

export function useNow(): number {
  const [nowMs, setNowMs] = useState(() => Date.now());

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), TICK_MS);
    return () => window.clearInterval(timer);
  }, []);

  return nowMs;
}
