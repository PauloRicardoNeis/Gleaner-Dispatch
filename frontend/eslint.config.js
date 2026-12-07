// ESLint configuration: the standard set from the Vite React + TypeScript template, plus one
// project rule (page keys go through usePageKeys).
import js from "@eslint/js";
import reactHooks from "eslint-plugin-react-hooks";
import reactRefresh from "eslint-plugin-react-refresh";
import { defineConfig, globalIgnores } from "eslint/config";
import globals from "globals";
import tseslint from "typescript-eslint";

export default defineConfig([
  globalIgnores(["dist", "storybook-static", "test-results", "playwright-report", "src/api/schema.d.ts"]),
  {
    files: ["**/*.{ts,tsx}"],
    extends: [
      js.configs.recommended,
      tseslint.configs.recommended,
      reactHooks.configs.flat.recommended,
      reactRefresh.configs.vite,
    ],
    languageOptions: { ecmaVersion: 2022, globals: globals.browser },
  },
  {
    // Page keys go through usePageKeys, which keeps them quiet while a dialog is open.
    files: ["src/**/*.{ts,tsx}"],
    ignores: ["src/components/frame/usePageKeys.ts"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          paths: [
            {
              name: "@mantine/hooks",
              importNames: ["useHotkeys"],
              message: "Use usePageKeys from components/frame/usePageKeys: it ignores keys while a dialog is open.",
            },
          ],
        },
      ],
    },
  },
  {
    files: ["scripts/**/*.mjs"],
    extends: [js.configs.recommended],
    languageOptions: { ecmaVersion: 2023, globals: globals.node },
  },
]);
