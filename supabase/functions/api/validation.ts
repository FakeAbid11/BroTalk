export function username(value: unknown): string {
  if (typeof value !== "string" || !/^[A-Za-z][A-Za-z0-9_]{2,23}$/.test(value))
    throw new Error(
      "Use 3–24 letters, numbers, or underscores; start with a letter",
    );
  return value;
}
export function password(value: unknown): string {
  if (typeof value !== "string" || value.length < 10 || value.length > 128)
    throw new Error("Password must contain 10–128 characters");
  return value;
}
export function internalEmail(value: string): string {
  return `${username(value).toLowerCase()}@users.brotalk.invalid`;
}
export function isUuid(value: unknown): boolean {
  return (
    typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(
      value,
    )
  );
}
