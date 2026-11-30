// Regenerates the typed API client input: `npm run generate:api`.
//
// 1. Downloads the OpenAPI description from the running backend into openapi.json (the snapshot
//    kept in Git). If the backend is not running, the existing snapshot is used as it is.
// 2. Turns openapi.json into TypeScript types in src/api/schema.d.ts.
//
// Another backend address: GLEANER_API_DOCS=http://localhost:8091/v3/api-docs npm run generate:api
import { readFile, writeFile } from "node:fs/promises";
import openapiTS, { astToString } from "openapi-typescript";

const docsUrl = process.env.GLEANER_API_DOCS ?? "http://localhost:8080/v3/api-docs";
const snapshotFile = new URL("../openapi.json", import.meta.url);
const typesFile = new URL("../src/api/schema.d.ts", import.meta.url);

async function downloadSnapshot() {
  let response;
  try {
    response = await fetch(docsUrl);
  } catch {
    console.log(`Backend not reachable at ${docsUrl}; using the existing openapi.json.`);
    return;
  }
  if (!response.ok) {
    throw new Error(`${docsUrl} answered HTTP ${response.status}`);
  }
  const description = await response.json();
  // The server address depends on the port the backend happened to run on; keep it out of Git.
  delete description.servers;
  await writeFile(snapshotFile, JSON.stringify(description, null, 2) + "\n");
  console.log(`Saved openapi.json from ${docsUrl}`);
}

await downloadSnapshot();

const description = JSON.parse(await readFile(snapshotFile, "utf8"));
const types = astToString(await openapiTS(description));
const header = "// GENERATED from openapi.json by `npm run generate:api`. Do not edit by hand.\n\n";
await writeFile(typesFile, header + types);
console.log("Wrote src/api/schema.d.ts");
