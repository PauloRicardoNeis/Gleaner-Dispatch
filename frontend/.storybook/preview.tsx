// Every story is drawn inside the same providers as the app (Mantine themed to the design, the
// data cache, a router), with the demo backend answering its API calls. The toolbar switches
// between the dark theme (the app's) and the light draft.
import "./demoFetch";
import "@mantine/core/styles.css";
import "../src/theme/tokens.css";
import "../src/theme/components.css";
import type { Decorator, Preview } from "@storybook/react-vite";
import { AppProviders } from "./AppProviders";

const withApp: Decorator = (Story, context) => (
  <AppProviders
    scheme={context.globals.scheme === "light" ? "light" : "dark"}
    route={(context.parameters.route as string | undefined) ?? "/"}
  >
    <Story />
  </AppProviders>
);

const preview: Preview = {
  decorators: [withApp],
  globalTypes: {
    scheme: {
      description: "Colour scheme",
      toolbar: {
        title: "Scheme",
        items: [
          { value: "dark", title: "Dark (the app)" },
          { value: "light", title: "Light (draft)" },
        ],
        dynamicTitle: true,
      },
    },
  },
  initialGlobals: { scheme: "dark" },
  parameters: {
    layout: "fullscreen",
    viewport: {
      options: {
        desktop: { name: "Desktop", styles: { width: "1280px", height: "800px" } },
        phone: { name: "Phone", styles: { width: "390px", height: "844px" } },
      },
    },
  },
};

export default preview;
