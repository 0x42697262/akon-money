import { describe, expect, it } from "vitest";
import { debugErrorKind, formatDebugEvent } from "../debug-log";

describe("formatDebugEvent", () => {
  it("formats stable metadata and flattens control characters", () => {
    expect(
      formatDebugEvent("Cache ready", {
        rows: 12,
        source: "stale\ncache",
        cache_written: true,
      })
    ).toBe('cache_ready rows=12 source="stale cache" cache_written=true');
  });

  it("drops fields that can contain private user text", () => {
    const line = formatDebugEvent("search submitted", {
      search: "private query",
      tag_name: "private tag",
      tagName: "private camel-case tag",
      category_name: "private category",
      path: "/private/file",
      query: "private query alias",
      filename: "private.csv",
      notes: "private note",
      result_count: 4,
    });

    expect(line).toBe("search_submitted result_count=4");
    expect(line).not.toContain("private");
  });
});

describe("debugErrorKind", () => {
  it("keeps structured kinds without copying error messages", () => {
    expect(debugErrorKind({ kind: "validation", message: "private value" })).toBe(
      "validation"
    );
    expect(debugErrorKind(new TypeError("private value"))).toBe("typeerror");
  });
});
