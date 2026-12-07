// Every page of the dashboard as the app shows it (frame included), on the demo data. These are
// the stories the visual tests photograph at desktop and phone size, dark and light.
import type { Meta, StoryObj } from "@storybook/react-vite";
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
export const Runs: Story = { parameters: { route: "/runs" } };
export const RunDetail: Story = { parameters: { route: "/runs/3" } };
export const Settings: Story = { parameters: { route: "/settings" } };
