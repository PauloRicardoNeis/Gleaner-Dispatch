// Unit tests for the transcript helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import { oneLine, parseTranscript, parseTranscriptLine, summarizeInput } from "./transcript";

describe("parseTranscriptLine", () => {
  it("shows assistant text", () => {
    const line = '{"type":"assistant","message":{"content":[{"type":"text","text":"I will add the tests."}]}}';
    expect(parseTranscriptLine(line)).toEqual([{ kind: "assistant", label: "Assistant", text: "I will add the tests." }]);
  });

  it("shows a tool call as its name and a one-line input summary", () => {
    const line =
      '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"git status\\n --short","description":"Look"}}]}}';
    expect(parseTranscriptLine(line)).toEqual([{ kind: "tool", label: "Tool call", text: "Bash: git status --short" }]);
  });

  it("returns one entry per block when a line has text and a tool call", () => {
    const line =
      '{"type":"assistant","message":{"content":[{"type":"text","text":"Reading."},{"type":"tool_use","name":"Read","input":{"file_path":"README.md"}}]}}';
    expect(parseTranscriptLine(line).map((entry) => entry.text)).toEqual(["Reading.", "Read: README.md"]);
  });

  it("leaves out an assistant line that has only thinking", () => {
    const line = '{"type":"assistant","message":{"content":[{"type":"thinking","thinking":"hm"}]}}';
    expect(parseTranscriptLine(line)).toEqual([]);
  });

  it("shows a tool result on one line, and a failed one as an error", () => {
    const ok = '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"line 1\\nline 2"}]}}';
    expect(parseTranscriptLine(ok)).toEqual([{ kind: "tool_result", label: "Tool result", text: "line 1 line 2" }]);

    const failed =
      '{"type":"user","message":{"content":[{"type":"tool_result","is_error":true,"content":[{"type":"text","text":"denied"}]}]}}';
    expect(parseTranscriptLine(failed)).toEqual([{ kind: "error", label: "Tool error", text: "denied" }]);
  });

  it("shows the final result with the number of turns", () => {
    const line = '{"type":"result","subtype":"success","is_error":false,"result":"All done.","num_turns":3,"permission_denials":[]}';
    expect(parseTranscriptLine(line)).toEqual([{ kind: "result", label: "Final result", text: "All done.\n(3 turns)" }]);
  });

  it("marks an error result and counts refused tool calls", () => {
    const line = '{"type":"result","subtype":"error_max_turns","is_error":true,"num_turns":40,"permission_denials":[{},{}]}';
    expect(parseTranscriptLine(line)).toEqual([
      { kind: "error", label: "Final result (error)", text: "error_max_turns\n(40 turns, 2 tool calls refused)" },
    ]);
  });

  it("shows a runner step as its command and exit code", () => {
    const line = '{"type":"gleaner","event":"tool","at":"2026-11-30T05:48:43Z","command":["git","status","--porcelain"],"exit":0,"output":"?? notes.md"}';
    expect(parseTranscriptLine(line)).toEqual([
      { kind: "runner", label: "Runner", text: "$ git status --porcelain (exit 0)\n?? notes.md" },
    ]);
  });

  it("shows a runner note without a command as its event and details, without the prompt", () => {
    const line = '{"type":"gleaner","event":"finished","at":"2026-11-30T05:48:43Z","status":"succeeded","prompt":"long"}';
    expect(parseTranscriptLine(line)).toEqual([{ kind: "runner", label: "Runner", text: "finished: status succeeded" }]);
  });

  it("shows the session start and wrapped error output", () => {
    expect(parseTranscriptLine('{"type":"system","subtype":"init","model":"opus"}')[0]?.text).toBe(
      "Session started, model opus",
    );
    expect(parseTranscriptLine('{"type":"stderr","text":"warning: x"}')).toEqual([
      { kind: "error", label: "Error output", text: "warning: x" },
    ]);
  });

  it("falls back to the raw line for anything it cannot read", () => {
    for (const line of ["not json <b>at all</b>", "[1,2]", '{"type":"brand_new","x":1}', '{"type":"assistant"}']) {
      expect(parseTranscriptLine(line)).toEqual([{ kind: "raw", label: "Output", text: line }]);
    }
  });
});

describe("summarizeInput", () => {
  it("prefers the most telling field", () => {
    expect(summarizeInput({ description: "List files", command: "ls -la" })).toBe("ls -la");
    expect(summarizeInput({ file_path: "src/App.tsx", content: "..." })).toBe("src/App.tsx");
  });

  it("falls back to compact JSON, and to nothing for an empty input", () => {
    expect(summarizeInput({ todos: [1, 2] })).toBe('{"todos":[1,2]}');
    expect(summarizeInput({})).toBe("");
    expect(summarizeInput(undefined)).toBe("");
  });
});

describe("oneLine", () => {
  it("joins lines and cuts long text", () => {
    expect(oneLine("a\n  b\tc")).toBe("a b c");
    expect(oneLine("abcdefghij", 5)).toBe("abcd…");
  });
});

describe("parseTranscript", () => {
  it("keeps only the last lines and says how many there were", () => {
    const text = ["one", "two", "", "three", "four"].join("\n") + "\n";
    const parsed = parseTranscript(text, 2);
    expect(parsed.totalLines).toBe(4);
    expect(parsed.shownLines).toBe(2);
    expect(parsed.entries.map((entry) => entry.text)).toEqual(["three", "four"]);
  });

  it("returns nothing for an empty transcript", () => {
    expect(parseTranscript("", 500)).toEqual({ entries: [], totalLines: 0, shownLines: 0 });
  });
});
