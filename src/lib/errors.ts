// The structured error shape every Rust command rejects with (see
// src-tauri/src/error.rs). Tauri delivers it as the rejection value.

export interface AppError {
  kind: "validation" | "not_found" | "storage" | "io";
  message?: string;
}

function isAppError(e: unknown): e is AppError {
  return (
    typeof e === "object" &&
    e !== null &&
    typeof (e as AppError).kind === "string"
  );
}

/** Human-readable message for any rejection (AppError or otherwise). */
export function errorMessage(e: unknown): string {
  if (isAppError(e)) {
    if (e.message) return e.message;
    return e.kind === "not_found" ? "not found" : "something went wrong";
  }
  if (e instanceof Error) return e.message;
  return String(e);
}
