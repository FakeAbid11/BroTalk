/** Keep the database's insert flag internal. A retried send returns the
 * original message without queueing a second notification. */
export function delivery(action: string, result: any) {
  if (action === "send") {
    return { response: result.message, notify: result.inserted === true };
  }
  return {
    response: result,
    notify: action === "call_start" && result.status === "ringing",
  };
}

// The callee can have multiple installations. A resolution hint lets every
// ringing phone remove its alert, even if the app has no foreground socket.
export function resolvesRing(action: string, call: { id?: string; status?: string; callee?: string } | null) {
  return ["call_accept", "call_decline", "call_end"].includes(action) &&
    !!call?.id && !!call.callee && !!call.status && call.status !== "ringing";
}

// Provider messages may contain identifiers or tokens. Only log a fixed set
// of categories, once per batch, even if many devices reject the notification.
const firebaseErrors = new Set([
  "INVALID_ARGUMENT", "UNREGISTERED", "SENDER_ID_MISMATCH", "QUOTA_EXCEEDED",
  "UNAVAILABLE", "INTERNAL", "THIRD_PARTY_AUTH_ERROR", "UNAUTHENTICATED",
  "PERMISSION_DENIED", "NOT_FOUND", "RESOURCE_EXHAUSTED",
]);

export async function pushFailures(requests: Promise<Response>[]) {
  const failures: Record<string, number> = {};
  await Promise.all(requests.map(async (request) => {
    let category = "network";
    try {
      const response = await request;
      if (response.ok) return;
      const payload = await response.json().catch(() => null);
      const error = payload?.error;
      const details = Array.isArray(error?.details) ? error.details : [];
      const code = details.find((d: { errorCode?: string } | null) =>
        d?.errorCode && firebaseErrors.has(d.errorCode)
      )?.errorCode ?? error?.status;
      category = response.status + ":" + (firebaseErrors.has(code) ? code : "UNKNOWN");
    } catch {
      // A rejected HTTP request has no provider response to inspect.
    }
    failures[category] = (failures[category] ?? 0) + 1;
  }));
  return failures;
}

export function roomFailure(error: unknown) {
  const failure = error as { code?: unknown; status?: unknown } | null;
  if (failure?.code === "not_found") return null;
  const status = failure?.status;
  return typeof status === "number" && status >= 400 && status <= 599
    ? status
    : "unknown";
}
