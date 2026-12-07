// Every kept picture still belongs to a story. Without this, removing or renaming a story would
// silently drop its checks and leave its pictures behind, never compared again. Removing a story
// on purpose therefore means deleting its pictures in the same change.
import { expect, test } from "@playwright/test";
import { readdirSync } from "node:fs";
import { screenshotsDir, shots } from "./catalogue";

test("every picture in screenshots/ belongs to a story of the catalogue", () => {
  const expected = new Set(shots().map((shot) => shot.file));
  const orphans = readdirSync(screenshotsDir).filter((file) => !expected.has(file));
  expect(orphans, "pictures with no story, scheme and screen size: delete them, or bring the story back").toEqual([]);
});
