// `tauri icon` also writes Android, iOS and Windows Store icons, which this app does not use.
import { rmSync, readdirSync } from "node:fs";
const dir = new URL("../icons/", import.meta.url);
for (const name of ["android", "ios"]) rmSync(new URL(name, dir), { recursive: true, force: true });
for (const name of readdirSync(dir)) {
  if (name.startsWith("Square") || name === "StoreLogo.png") rmSync(new URL(name, dir));
}
