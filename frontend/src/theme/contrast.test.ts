import { DEFAULT_THEME, getPrimaryShade, mergeMantineTheme } from "@mantine/core";
import { describe, expect, it } from "vitest";
import { checkboxIconContrast, contrastVariables, variantColorResolver } from "./contrast";
import { cssVariablesResolver, theme as override } from "./theme";

const theme = mergeMantineTheme(DEFAULT_THEME, override);

/** WCAG 2 contrast ratio of two #rrggbb colours. */
function contrastRatio(a: string, b: string): number {
  const luminance = (hex: string) => {
    const [r, g, b] = [1, 3, 5].map((i) => {
      const v = parseInt(hex.slice(i, i + 2), 16) / 255;
      return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * r! + 0.7152 * g! + 0.0722 * b!;
  };
  const [light, dark] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (light! + 0.05) / (dark! + 0.05);
}

/** The colour behind "var(--mantine-color-black)" or "var(--mantine-color-white)". */
function resolve(variable: string | undefined): string {
  return variable === "var(--mantine-color-black)" ? theme.black : variable === "var(--mantine-color-white)" ? theme.white : `unexpected ${variable}`;
}

describe.each(["dark", "light"] as const)("a filled primary colour in the %s scheme", (scheme) => {
  const background = theme.colors[theme.primaryColor]![getPrimaryShade(theme, scheme)]!;
  const variables = cssVariablesResolver(theme)[scheme];
  const text = resolve(variables[`--mantine-color-${theme.primaryColor}-contrast`]);

  it("has text that reaches WCAG AA (4.5:1)", () => {
    expect(contrastRatio(text, background)).toBeGreaterThanOrEqual(4.5);
  });

  it("is the colour Mantine's autoContrast would choose for that scheme's shade", () => {
    expect(contrastVariables(theme, scheme)[`--mantine-color-${theme.primaryColor}-contrast`]).toBe(
      contrastRatio(theme.black, background) > contrastRatio(theme.white, background) ? "var(--mantine-color-black)" : "var(--mantine-color-white)",
    );
  });
});

describe("variantColorResolver", () => {
  it("gives filled theme colours the per-scheme text colour", () => {
    expect(variantColorResolver({ color: theme.primaryColor, theme, variant: "filled" }).color).toBe("var(--mantine-color-sage-contrast)");
    expect(variantColorResolver({ color: "rust", theme, variant: "filled" }).color).toBe("var(--mantine-color-rust-contrast)");
  });

  it("leaves a colour with a shade, other variants and autoContrast off as Mantine has them", () => {
    expect(variantColorResolver({ color: "sage.2", theme, variant: "filled" }).color).toBe("var(--mantine-color-black)");
    expect(variantColorResolver({ color: "sage", theme, variant: "light" }).color).toBe("var(--mantine-color-sage-light-color)");
    expect(variantColorResolver({ color: "sage", theme, variant: "filled", autoContrast: false }).color).toBe("var(--mantine-color-white)");
  });
});

describe("checkboxIconContrast", () => {
  it("colours the check mark of a filled box per scheme, unless it sets its own", () => {
    expect(checkboxIconContrast(theme, {})).toBe("var(--mantine-color-sage-contrast)");
    expect(checkboxIconContrast(theme, { iconColor: "rust" })).toBeUndefined();
    expect(checkboxIconContrast(theme, { variant: "outline" })).toBeUndefined();
  });
});
