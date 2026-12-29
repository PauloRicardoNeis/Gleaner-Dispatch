// Every page of the dashboard as the app shows it (frame included), on the demo data. These are
// the stories the visual tests photograph at desktop and phone size, dark and light.
import type { Meta, StoryObj } from "@storybook/react-vite";
import { screen, userEvent } from "storybook/test";
import { App } from "../App";

const meta = {
  title: "Pages",
  component: App,
} satisfies Meta<typeof App>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Today: Story = { parameters: { route: "/" } };
export const Plans: Story = { parameters: { route: "/plans" } };
export const Backlog: Story = { parameters: { route: "/backlog" } };
export const BacklogTaskWaitingForReview: Story = { parameters: { route: "/backlog?task=invoice-export-tests" } };
export const BacklogNewTask: Story = { parameters: { route: "/backlog?new=1" } };
export const BacklogEditTask: Story = { parameters: { route: "/backlog?task=invoice-export-tests&edit=1" } };
export const Runs: Story = { parameters: { route: "/runs" } };
export const RunDetail: Story = { parameters: { route: "/runs/3" } };
export const Settings: Story = { parameters: { route: "/settings" } };

/** Opens one of the frame's dialogs with the keys a person would press, and waits until it shows. */
function openDialogWith(keys: string): Story["play"] {
  return async () => {
    await userEvent.keyboard(keys);
    await screen.findByRole("dialog");
  };
}

// The frame's dialogs, over the page they are most often opened from. (Stopping a run and
// cancelling a task ask with the browser's own confirm box, which is not part of the page.)
export const RecordAReading: Story = { parameters: { route: "/plans" }, play: openDialogWith("r") };
export const CommandSearch: Story = { parameters: { route: "/" }, play: openDialogWith("{Control>}k{/Control}") };

/** Opens one of a page's own dialogs with the button a person would click, and waits until it shows. */
function openDialogByButton(name: string): Story["play"] {
  return async () => {
    await userEvent.click(await screen.findByRole("button", { name }));
    await screen.findByRole("dialog");
  };
}

// The Settings page's edit forms and its question before live mode.
export const SettingsEditPlan: Story = { parameters: { route: "/settings" }, play: openDialogByButton("Edit Claude Max 5x") };
export const SettingsEditRoute: Story = { parameters: { route: "/settings" }, play: openDialogByButton("Edit route Code tasks") };
export const SettingsEditExecutor: Story = { parameters: { route: "/settings" }, play: openDialogByButton("Edit executor codex-local") };
export const SettingsSwitchToLive: Story = { parameters: { route: "/settings" }, play: openDialogByButton("Switch to live…") };
