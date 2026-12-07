// Answers the dashboard's API calls inside the browser with the demo backend of
// mock/demoBackend.ts, so stories need no server. Installed before any story module loads (the API
// client keeps the fetch it finds when it is created).
import { createDemoBackend, type DemoBackend, type Json } from "../mock/demoBackend.ts";

let backend: DemoBackend = createDemoBackend(Date.now());

/** Starts every story from the same data, as it was at this moment. */
export function resetDemoData(): void {
  backend = createDemoBackend(Date.now());
}

const realFetch = globalThis.fetch.bind(globalThis);

async function demoFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  const request = new Request(input, init);
  const url = new URL(request.url);
  if (!url.pathname.startsWith("/api/")) {
    return realFetch(input, init);
  }
  const text = request.method === "POST" || request.method === "PATCH" ? await request.text() : "";
  let body: Json;
  try {
    body = text === "" ? {} : (JSON.parse(text) as Json);
  } catch {
    body = {};
  }
  const answer = backend(request.method, url.pathname, url.searchParams, body);
  if (answer == null) {
    return Response.json({ detail: `The demo backend has no ${request.method} ${url.pathname}` }, { status: 404 });
  }
  const [status, payload] = answer;
  return typeof payload === "string"
    ? new Response(payload, { status, headers: { "Content-Type": "text/plain" } })
    : Response.json(payload, { status });
}

globalThis.fetch = demoFetch;
