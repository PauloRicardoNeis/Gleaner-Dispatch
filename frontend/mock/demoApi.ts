// A demo backend inside the Vite dev server: `npm run dev:demo` serves made-up plans, tasks and
// runs (the scenario of the design boards, see demoBackend.ts) at /api, so the dashboard can be
// seen and screenshot without the Java backend or any real quota. POSTs change the in-memory data,
// so buttons work. Never used by `npm run dev` or by the built app.
import type { IncomingMessage, ServerResponse } from "node:http";
import type { Plugin } from "vite";
import { createDemoBackend } from "./demoBackend.ts";

type Json = Record<string, unknown>;

function send(res: ServerResponse, status: number, body: unknown, type = "application/json") {
  res.statusCode = status;
  res.setHeader("Content-Type", type);
  res.end(type === "application/json" ? JSON.stringify(body) : String(body));
}

async function readBody(req: IncomingMessage): Promise<Json> {
  let text = "";
  for await (const chunk of req) {
    text += chunk;
  }
  try {
    return text === "" ? {} : (JSON.parse(text) as Json);
  } catch {
    return {};
  }
}

export function demoApi(): Plugin {
  const backend = createDemoBackend();
  return {
    name: "gleaner-demo-api",
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const url = new URL(req.url ?? "/", "http://demo");
        if (!url.pathname.startsWith("/api/")) {
          next();
          return;
        }
        const body = req.method === "POST" || req.method === "PATCH" ? await readBody(req) : {};
        const answer = backend(req.method ?? "GET", url.pathname, url.searchParams, body);
        if (answer == null) {
          send(res, 404, { detail: `The demo backend has no ${req.method} ${url.pathname}` });
          return;
        }
        const [status, payload] = answer;
        send(res, status, payload, typeof payload === "string" ? "text/plain" : "application/json");
      });
    },
  };
}
