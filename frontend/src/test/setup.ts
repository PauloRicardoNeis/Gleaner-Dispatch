// Runs before every test file. The component tests (*.test.tsx) run in jsdom, which lacks a few
// browser APIs that Mantine and the pages use; the tests of the pure helpers run in Node and need
// none of this.
import { afterEach } from "vitest";

if (typeof window !== "undefined") {
  window.matchMedia ??= (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false,
  });
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
  Element.prototype.scrollIntoView ??= () => undefined;

  afterEach(async () => {
    const { cleanup } = await import("@testing-library/react");
    cleanup();
  });
}
