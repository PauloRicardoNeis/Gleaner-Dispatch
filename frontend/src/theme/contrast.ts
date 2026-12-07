// The text colour on a filled colour (a primary button, a checked box), chosen per colour scheme.
//
// Mantine's autoContrast picks black or white text from the colour's primary shade, but always
// from the LIGHT scheme's shade (it parses the colour without a scheme). With a primaryShade that
// differs per scheme that choice is wrong in the other scheme: in the dark app, near-white text on
// the light sage. Mantine already solves this for its "virtual" colours with a per-scheme CSS
// variable, --mantine-color-<name>-contrast; the pieces here do the same for ordinary colours:
//
//   contrastVariables       the variable for every theme colour, for one scheme (cssVariablesResolver)
//   variantColorResolver    filled Button, Badge, ActionIcon... take their text colour from it
//   checkboxIconContrast    the check mark of a Checkbox, which Mantine colours on its own
import {
  defaultVariantColorsResolver,
  getAutoContrastValue,
  getContrastColor,
  isVirtualColor,
  keys,
  parseThemeColor,
  type MantineColorScheme,
  type MantineTheme,
  type VariantColorsResolver,
} from "@mantine/core";

/** The per-scheme text colour of a colour given without a shade ("sage", not "sage.7"), if autoContrast applies. */
export function filledContrast(theme: MantineTheme, color: string | undefined, autoContrast?: boolean): string | undefined {
  if (!getAutoContrastValue(autoContrast, theme)) {
    return undefined;
  }
  const parsed = parseThemeColor({ color: color || theme.primaryColor, theme });
  if (!parsed.isThemeColor || parsed.shade !== undefined || isVirtualColor(theme.colors[parsed.color])) {
    return undefined;
  }
  return `var(--mantine-color-${parsed.color}-contrast)`;
}

/** --mantine-color-<name>-contrast for every ordinary theme colour, as autoContrast decides it in this scheme. */
export function contrastVariables(theme: MantineTheme, colorScheme: Exclude<MantineColorScheme, "auto">): Record<string, string> {
  const variables: Record<string, string> = {};
  for (const name of keys(theme.colors)) {
    if (!isVirtualColor(theme.colors[name])) {
      variables[`--mantine-color-${name}-contrast`] = getContrastColor({ color: name, theme, colorScheme, autoContrast: true });
    }
  }
  return variables;
}

export const variantColorResolver: VariantColorsResolver = (input) => {
  const colors = defaultVariantColorsResolver(input);
  const contrast = input.variant === "filled" ? filledContrast(input.theme, input.color, input.autoContrast) : undefined;
  return contrast === undefined ? colors : { ...colors, color: contrast };
};

/** The check mark colour of a filled Checkbox (the default variant), unless the box sets its own. */
export function checkboxIconContrast(
  theme: MantineTheme,
  props: { color?: string; iconColor?: string; variant?: string; autoContrast?: boolean },
): string | undefined {
  const filled = props.variant === undefined || props.variant === "filled";
  return filled && props.iconColor === undefined ? filledContrast(theme, props.color, props.autoContrast) : undefined;
}
