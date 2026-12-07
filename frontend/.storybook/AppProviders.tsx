// The providers every story is drawn inside, as in the app (src/main.tsx): Mantine themed to the
// design, a fresh data cache (and fresh demo data) per story, and a router at the story's page.
import { MantineProvider } from "@mantine/core";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import { MemoryRouter } from "react-router";
import { cssVariablesResolver, theme } from "../src/theme/theme";
import { resetDemoData } from "./demoFetch";

export function AppProviders({ scheme, route, children }: { scheme: "light" | "dark"; route: string; children: ReactNode }) {
  const [client] = useState(() => {
    resetDemoData();
    const created = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false, staleTime: Infinity } } });
    // The visual tests wait until every request is answered before taking a picture.
    (window as unknown as { __gleanerQueries: QueryClient }).__gleanerQueries = created;
    return created;
  });
  return (
    <MantineProvider theme={theme} cssVariablesResolver={cssVariablesResolver} forceColorScheme={scheme}>
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[route]}>{children}</MemoryRouter>
      </QueryClientProvider>
    </MantineProvider>
  );
}
