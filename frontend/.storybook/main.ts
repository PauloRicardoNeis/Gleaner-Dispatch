// Storybook: the catalogue of the dashboard's parts and pages, on made-up data (mock/demoBackend.ts)
// answered inside the browser, so no backend is needed. `npm run storybook` to browse it,
// `npm run build-storybook` for the static copy the visual tests photograph.
import type { StorybookConfig } from "@storybook/react-vite";

const config: StorybookConfig = {
  framework: "@storybook/react-vite",
  stories: ["../src/**/*.stories.tsx"],
  core: { disableTelemetry: true },
};

export default config;
