// Pure helpers that turn a run's transcript into readable entries. The transcript is plain text
// with one JSON object per line: Claude Code's stream-json output, the runner's own steps
// ("type":"gleaner") and wrapped plain output ("stdout", "stderr"). A line that is not JSON, or
// has a shape this file does not know, is shown as it is. Tested in transcript.test.ts.

export type TranscriptKind = "assistant" | "tool" | "tool_result" | "result" | "runner" | "system" | "error" | "raw";

/** One thing to show: a short label and a text. The text is always shown as text, never as HTML. */
export interface TranscriptEntry {
  kind: TranscriptKind;
  label: string;
  text: string;
}

/** What parseTranscript returns: the entries of the last lines, and how much was left out. */
export interface ParsedTranscript {
  entries: TranscriptEntry[];
  totalLines: number;
  shownLines: number;
}

/** Longest one-line summary (of a tool's input, a tool's result, a runner step). */
const SUMMARY_LENGTH = 200;

/** The input fields that say best what a tool call does, most telling first. */
const TELLING_FIELDS = ["command", "file_path", "path", "pattern", "url", "query", "description", "prompt"];

type JsonObject = Record<string, unknown>;

function isObject(value: unknown): value is JsonObject {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Squeezes a text onto one line and cuts it at `maxLength` with "…". */
export function oneLine(text: string, maxLength: number = SUMMARY_LENGTH): string {
  const flat = text.replace(/\s+/g, " ").trim();
  return flat.length > maxLength ? `${flat.slice(0, maxLength - 1)}…` : flat;
}

/**
 * A tool call's input on one line: its most telling field ("git status", "src/App.tsx"), or the
 * whole input as compact JSON when it has none of the known fields.
 */
export function summarizeInput(input: unknown): string {
  if (typeof input === "string") {
    return oneLine(input);
  }
  if (!isObject(input)) {
    return input == null ? "" : oneLine(JSON.stringify(input));
  }
  for (const field of TELLING_FIELDS) {
    const value = input[field];
    if (typeof value === "string" && value.trim() !== "") {
      return oneLine(value);
    }
  }
  return Object.keys(input).length === 0 ? "" : oneLine(JSON.stringify(input));
}

/** The text of a "content" value: a string, or a list of blocks of which the text ones are joined. */
function contentText(content: unknown): string {
  if (typeof content === "string") {
    return content;
  }
  if (!Array.isArray(content)) {
    return "";
  }
  return content
    .map((block: unknown) => (isObject(block) && typeof block.text === "string" ? block.text : ""))
    .filter((text) => text !== "")
    .join("\n");
}

/** The blocks of an "assistant" or "user" line: {"message":{"content":[...]}}. */
function messageBlocks(line: JsonObject): unknown[] {
  const message = line.message;
  if (!isObject(message)) {
    return [];
  }
  if (typeof message.content === "string") {
    return [{ type: "text", text: message.content }];
  }
  return Array.isArray(message.content) ? message.content : [];
}

function assistantEntries(line: JsonObject): TranscriptEntry[] {
  const entries: TranscriptEntry[] = [];
  for (const block of messageBlocks(line)) {
    if (!isObject(block)) {
      continue;
    }
    if (block.type === "text" && typeof block.text === "string" && block.text.trim() !== "") {
      entries.push({ kind: "assistant", label: "Assistant", text: block.text });
    } else if (block.type === "tool_use") {
      const name = typeof block.name === "string" ? block.name : "tool";
      const summary = summarizeInput(block.input);
      entries.push({ kind: "tool", label: "Tool call", text: summary !== "" ? `${name}: ${summary}` : name });
    }
  }
  return entries;
}

function toolResultEntries(line: JsonObject): TranscriptEntry[] {
  const entries: TranscriptEntry[] = [];
  for (const block of messageBlocks(line)) {
    if (isObject(block) && block.type === "tool_result") {
      const text = oneLine(contentText(block.content));
      const failed = block.is_error === true;
      entries.push({
        kind: failed ? "error" : "tool_result",
        label: failed ? "Tool error" : "Tool result",
        text: text !== "" ? text : "(no output)",
      });
    }
  }
  return entries;
}

function resultEntry(line: JsonObject): TranscriptEntry {
  const failed = line.is_error === true;
  const facts: string[] = [];
  if (typeof line.num_turns === "number") {
    facts.push(`${line.num_turns} turns`);
  }
  if (Array.isArray(line.permission_denials) && line.permission_denials.length > 0) {
    facts.push(`${line.permission_denials.length} tool calls refused`);
  }
  const text = typeof line.result === "string" && line.result !== "" ? line.result : String(line.subtype ?? "finished");
  return {
    kind: failed ? "error" : "result",
    label: failed ? "Final result (error)" : "Final result",
    text: facts.length > 0 ? `${text}\n(${facts.join(", ")})` : text,
  };
}

/** A step of the runner itself: a git command with its exit code, or a note such as "finished". */
function runnerEntry(line: JsonObject): TranscriptEntry {
  const event = typeof line.event === "string" ? line.event : "step";
  if (Array.isArray(line.command)) {
    const exit = typeof line.exit === "number" ? ` (exit ${line.exit})` : "";
    const output = typeof line.output === "string" && line.output.trim() !== "" ? `\n${oneLine(line.output)}` : "";
    return { kind: "runner", label: "Runner", text: `$ ${oneLine(line.command.join(" "))}${exit}${output}` };
  }
  const details: string[] = [];
  for (const [key, value] of Object.entries(line)) {
    if (key !== "type" && key !== "event" && key !== "at" && key !== "prompt" && value != null) {
      details.push(`${key} ${typeof value === "string" ? value : JSON.stringify(value)}`);
    }
  }
  const text = details.length > 0 ? `${event}: ${oneLine(details.join(", "))}` : event;
  return { kind: "runner", label: "Runner", text };
}

function systemEntry(line: JsonObject): TranscriptEntry {
  const subtype = typeof line.subtype === "string" ? line.subtype : "message";
  const model = typeof line.model === "string" ? `, model ${line.model}` : "";
  const text = subtype === "init" ? `Session started${model}` : subtype;
  return { kind: "system", label: "System", text };
}

/** One transcript line as zero or more entries. Never throws; an unreadable line comes back raw. */
export function parseTranscriptLine(line: string): TranscriptEntry[] {
  const raw: TranscriptEntry[] = [{ kind: "raw", label: "Output", text: line }];
  let parsed: unknown;
  try {
    parsed = JSON.parse(line);
  } catch {
    return raw;
  }
  if (!isObject(parsed)) {
    return raw;
  }

  switch (parsed.type) {
    case "assistant": {
      const entries = assistantEntries(parsed);
      // An assistant line with only blocks that are not shown (thinking) is left out.
      return entries.length > 0 || messageBlocks(parsed).length > 0 ? entries : raw;
    }
    case "user": {
      const entries = toolResultEntries(parsed);
      return entries.length > 0 || messageBlocks(parsed).length > 0 ? entries : raw;
    }
    case "result":
      return [resultEntry(parsed)];
    case "gleaner":
      return [runnerEntry(parsed)];
    case "system":
      return [systemEntry(parsed)];
    case "stderr":
      return [{ kind: "error", label: "Error output", text: typeof parsed.text === "string" ? parsed.text : line }];
    case "stdout":
      return [{ kind: "raw", label: "Output", text: typeof parsed.text === "string" ? parsed.text : line }];
    default:
      return raw;
  }
}

/** The entries of the last `maxLines` non-empty lines of a transcript. */
export function parseTranscript(text: string, maxLines: number): ParsedTranscript {
  const lines = text.split("\n").filter((line) => line.trim() !== "");
  const shown = lines.slice(-maxLines);
  return {
    entries: shown.flatMap(parseTranscriptLine),
    totalLines: lines.length,
    shownLines: shown.length,
  };
}
