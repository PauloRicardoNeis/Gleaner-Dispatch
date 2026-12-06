// True on a narrow screen, where working pages show one column (see panes.tsx).
import { useMediaQuery } from "@mantine/hooks";

export function useIsPhone(): boolean {
  return useMediaQuery("(max-width: 760px)", false, { getInitialValueInEffect: false }) ?? false;
}

