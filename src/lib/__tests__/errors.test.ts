import { describe, expect, it } from "vitest";
import { errorMessage } from "../errors";

// The shapes here mirror src-tauri/src/error.rs (serde adjacently-tagged:
// { kind, message? }) — if that contract changes, these tests must too.
describe("errorMessage", () => {
  it("unwraps an AppError's message", () => {
    expect(errorMessage({ kind: "validation", message: "amount must be positive" })).toBe(
      "amount must be positive"
    );
    expect(errorMessage({ kind: "storage", message: "database error: locked" })).toBe(
      "database error: locked"
    );
    expect(errorMessage({ kind: "io", message: "permission denied" })).toBe("permission denied");
  });

  it("handles the message-less not_found variant", () => {
    expect(errorMessage({ kind: "not_found" })).toBe("not found");
  });

  it("falls back for a kinded error with no message", () => {
    expect(errorMessage({ kind: "storage" })).toBe("something went wrong");
  });

  it("unwraps plain Errors", () => {
    expect(errorMessage(new Error("boom"))).toBe("boom");
  });

  it("stringifies anything else", () => {
    expect(errorMessage("raw string")).toBe("raw string");
    expect(errorMessage(42)).toBe("42");
    expect(errorMessage(undefined)).toBe("undefined");
    // an object without a string `kind` is not an AppError
    expect(errorMessage({ kind: 5 })).toBe("[object Object]");
  });
});
