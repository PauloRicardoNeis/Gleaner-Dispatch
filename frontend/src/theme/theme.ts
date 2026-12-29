// The Mantine theme, made from the visual system of the design spec: graphite surfaces with no
// blue, one muted sage accent, rust only for "needs you", IBM Plex, near-square corners.
// The same values exist as CSS variables in tokens.css for the hand-written parts.
import { Checkbox, createTheme, type CSSVariablesResolver, type MantineColorsTuple } from "@mantine/core";
import { checkboxIconContrast, contrastVariables, variantColorResolver } from "./contrast";

/** Sage, light to dark; index 4 (#A8C09A) is the accent itself. */
const sage: MantineColorsTuple = [
  "#F1F5EE",
  "#DFE8D9",
  "#CBD9C1",
  "#B9CCAD",
  "#A8C09A",
  "#93AC85",
  "#7C9470",
  "#647A5A",
  "#4C5D44",
  "#35412F",
];

/** Rust, for things that wait on you; index 5 (#E0764A) is the colour itself. */
const rust: MantineColorsTuple = [
  "#FCEEE8",
  "#F7D6C8",
  "#F1BBA4",
  "#EBA080",
  "#E68A64",
  "#E0764A",
  "#C5623A",
  "#A34F2E",
  "#7F3D24",
  "#5C2C1A",
];

/** Mantine's dark scale, replaced by the graphite of the spec: text at 0, page at 8. */
const dark: MantineColorsTuple = [
  "#ECEFEA",
  "#C9CEC8",
  "#A2A9A2",
  "#7A817B",
  "#3A403C",
  "#2C312E",
  "#1B1E1C",
  "#151716",
  "#101211",
  "#0B0C0B",
];

export const theme = createTheme({
  primaryColor: "sage",
  // Dark (the app): the accent itself, dark text on it. Light (draft): a deeper sage that reads on
  // a light page, light text on it (8, not 7: on 7 neither black nor white text reaches 4.5:1).
  // The text colour follows the scheme through contrast.ts; contrast.test.ts checks both.
  primaryShade: { light: 8, dark: 4 },
  colors: { sage, rust, dark },
  white: "#ECEFEA",
  black: "#101211",
  fontFamily: "'IBM Plex Sans', system-ui, sans-serif",
  fontFamilyMonospace: "'IBM Plex Mono', ui-monospace, monospace",
  headings: { fontFamily: "'IBM Plex Sans', system-ui, sans-serif", fontWeight: "600" },
  defaultRadius: "sm",
  radius: { xs: "2px", sm: "3px", md: "4px", lg: "4px", xl: "4px" },
  fontSizes: { xs: "11px", sm: "13px", md: "14px", lg: "15px", xl: "17px" },
  cursorType: "pointer",
  focusRing: "auto",
  autoContrast: true,
  luminanceThreshold: 0.45,
  variantColorResolver,
  components: {
    Checkbox: Checkbox.extend({ vars: (theme, props) => ({ root: { "--checkbox-icon-color": checkboxIconContrast(theme, props) } }) }),
    Button: { defaultProps: { radius: "sm" } },
    // The close button is an icon alone, so it gets a name for screen readers.
    Modal: { defaultProps: { radius: "md", overlayProps: { backgroundOpacity: 0.6, blur: 2 }, closeButtonProps: { "aria-label": "Close" } } },
  },
});

/**
 * Page and panel colours that Mantine derives from the dark scale, pinned to the spec's values,
 * and the per-scheme text colour on each filled colour (contrast.ts).
 */
export const cssVariablesResolver: CSSVariablesResolver = (resolved) => ({
  variables: {},
  // The light draft (see tokens.css); the app itself is dark only.
  light: {
    ...contrastVariables(resolved, "light"),
    "--mantine-color-body": "#F3F4F1",
    "--mantine-color-text": "#161917",
    "--mantine-color-dimmed": "#545B55",
    "--mantine-color-default": "#FFFFFF",
    "--mantine-color-default-hover": "#EEF0EC",
    "--mantine-color-default-border": "#D3D8D1",
    "--mantine-color-placeholder": "#858C86",
  },
  dark: {
    ...contrastVariables(resolved, "dark"),
    "--mantine-color-body": "#101211",
    "--mantine-color-text": "#ECEFEA",
    "--mantine-color-dimmed": "#A2A9A2",
    "--mantine-color-default": "#1B1E1C",
    "--mantine-color-default-hover": "#222624",
    "--mantine-color-default-border": "#2C312E",
    "--mantine-color-placeholder": "#7A817B",
  },
});
