// Entry point: starts React, Mantine (themed to the design), the router and the data cache,
// then renders <App />.
import "@mantine/core/styles.css";
import "./theme/tokens.css";
import "./theme/components.css";
import { MantineProvider } from "@mantine/core";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router";
import { App } from "./App";
import { cssVariablesResolver, theme } from "./theme/theme";

// Every query reloads once a minute while the page is open, and one failed request is retried once.
const queryClient = new QueryClient({
  defaultOptions: {
    queries: { refetchInterval: 60 * 1000, staleTime: 10 * 1000, retry: 1 },
  },
});

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <MantineProvider theme={theme} cssVariablesResolver={cssVariablesResolver} forceColorScheme="dark">
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <App />
        </BrowserRouter>
      </QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
);
