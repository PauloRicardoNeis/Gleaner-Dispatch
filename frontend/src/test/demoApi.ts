// The API client of the component tests: the same typed client as src/api/client.ts, answered by
// the demo backend (mock/demoBackend.ts) in memory instead of over the network. A test swaps it in
// with vi.mock("…/api/client") and reads `requests` to see what the page asked the backend to do.
import createClient from "openapi-fetch";
import { createDemoBackend, type DemoBackend } from "../../mock/demoBackend";
import type { paths } from "../api/schema";

let backend: DemoBackend = createDemoBackend();

/** Every call the app made since the last reset, as "METHOD /path". */
export const requests: string[] = [];

/** Fresh demo data and an empty request log; call it before each test. */
export function resetDemoBackend(): void {
  backend = createDemoBackend();
  requests.length = 0;
}

async function demoFetch(request: Request): Promise<Response> {
  const url = new URL(request.url);
  const text = await request.text();
  requests.push(`${request.method} ${url.pathname}`);
  const answer = backend(request.method, url.pathname, url.searchParams, text === "" ? {} : JSON.parse(text));
  if (answer == null) {
    return Response.json({ detail: `The demo backend has no ${request.method} ${url.pathname}` }, { status: 404 });
  }
  const [status, payload] = answer;
  return typeof payload === "string"
    ? new Response(payload, { status, headers: { "Content-Type": "text/plain" } })
    : Response.json(payload, { status });
}

export const demoApiClient = createClient<paths>({ baseUrl: "http://demo", fetch: demoFetch });
