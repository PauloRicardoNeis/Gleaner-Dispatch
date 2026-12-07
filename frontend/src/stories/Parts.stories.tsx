// The small shared parts, each with every look it has. One look per meaning (see "Status dot"
// in the design spec), so these are also the legend of the colours.
import type { Meta, StoryObj } from "@storybook/react-vite";
import { Stack, Group } from "@mantine/core";
import { Kbd, Meter, Notice, SectionLabel, StatTile, StatusDot } from "../components/ui/parts";
import { KV, PageBar, StatusBar } from "../components/ui/panes";
import type { DotKind } from "../lib/model";

const meta = { title: "Parts" } satisfies Meta;
export default meta;
type Story = StoryObj<typeof meta>;

const dots: [DotKind, string][] = [
  ["ripe", "Ripe or ready"],
  ["growing", "Growing or waiting"],
  ["needs", "Needs you"],
  ["running", "Running"],
  ["idle", "Idle"],
  ["muted", "Learning, paused or done"],
];

export const StatusDots: Story = {
  render: () => (
    <Stack p="lg" gap="sm">
      {dots.map(([kind, label]) => (
        <Group key={kind} gap="xs">
          <StatusDot kind={kind} label={label} />
          <span>{label}</span>
        </Group>
      ))}
    </Stack>
  ),
};

export const Meters: Story = {
  render: () => (
    <Stack p="lg" gap="md" w={360}>
      <Meter label="42 percent ripe" parts={[{ percent: 42, look: "acc" }]} />
      <Meter label="30 percent used, 25 lined up" parts={[{ percent: 55, look: "acc-outline" }, { percent: 30, look: "acc" }]} />
      <Meter label="80 percent, over the line" parts={[{ percent: 80, look: "rust" }]} />
      <Meter label="Plain" parts={[{ percent: 64, look: "text" }]} />
    </Stack>
  ),
};

export const StatTiles: Story = {
  render: () => (
    <Group p="lg" gap="xl" align="flex-start">
      <StatTile label="Ripe now" value="38.6%" note="ChatGPT Plus, resets in 3 d" tone="acc" />
      <StatTile label="Runs today" value="4" note="3 succeeded, 1 failed" />
      <StatTile label="Learning" value="—" note="2 more cycles" tone="dim" />
    </Group>
  ),
};

export const LabelsKeysAndNotices: Story = {
  render: () => (
    <Stack p="lg" gap="md" w={520}>
      <SectionLabel count={3}>Up next</SectionLabel>
      <SectionLabel count={1} rust>
        Needs you
      </SectionLabel>
      <Group gap="xs">
        <Kbd>⌘</Kbd>
        <Kbd>K</Kbd>
        <span className="muted">search</span>
      </Group>
      <Notice>Dispatch is paused for every plan.</Notice>
      <Notice tone="rust">The Codex usage reading broke 6 hours ago: sign in to Codex again.</Notice>
    </Stack>
  ),
};

export const PageFrameParts: Story = {
  render: () => (
    <Stack gap={0}>
      <PageBar title="Backlog" summary="12 tasks, 3 ready" />
      <Stack p="lg" gap={4} w={360}>
        <KV k="Plan">ChatGPT Plus</KV>
        <KV k="Estimate" mono>
          5% of 7 d
        </KV>
      </Stack>
      <StatusBar items={["12 tasks", "3 ready"]} keys="↑↓ move · Enter open · N new" />
    </Stack>
  ),
};
