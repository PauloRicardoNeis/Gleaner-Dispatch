// What the visual tests photograph: every story of the built catalogue (storybook-static/
// index.json), in each colour scheme, at each screen size, and the name of each picture in
// screenshots/. A new story is photographed without touching this file; its first picture has to
// be made with --update-snapshots (see README).
import { readFileSync } from "node:fs";

interface Entry {
  id: string;
  type: string;
}

export const schemes = ["dark", "light"] as const;

export const screens = {
  desktop: { width: 1280, height: 800 },
  phone: { width: 390, height: 844 },
} as const;

export interface Shot {
  storyId: string;
  scheme: (typeof schemes)[number];
  screen: keyof typeof screens;
  size: { width: number; height: number };
  /** The picture's file name in screenshots/ (the config's snapshotPathTemplate puts it there). */
  file: string;
}

/** Every picture the stories of the built catalogue call for. */
export function shots(): Shot[] {
  const index = JSON.parse(readFileSync("storybook-static/index.json", "utf8")) as { entries: Record<string, Entry> };
  const stories = Object.values(index.entries).filter((entry) => entry.type === "story");
  return stories.flatMap((story) =>
    schemes.flatMap((scheme) =>
      (Object.keys(screens) as (keyof typeof screens)[]).map((screen) => ({
        storyId: story.id,
        scheme,
        screen,
        size: screens[screen],
        file: `${story.id}--${scheme}-${screen}.png`,
      })),
    ),
  );
}

/** The folder of the kept pictures; must match snapshotPathTemplate in playwright.visual.config.ts. */
export const screenshotsDir = new URL("./screenshots/", import.meta.url);
