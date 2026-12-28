import { memo } from "react";
import { ExternalLink } from "lucide-react";
import { openUrl } from "@tauri-apps/plugin-opener";
import { isTauri } from "@tauri-apps/api/core";

// Only inspect the text. A preview must never notify an external site that
// someone has read a message, or fetch a URL on the reader's private network.
export function previewLink(body: string) {
  for (const match of body.matchAll(/(?<![\p{L}\p{N}_/])https?:\/\/[^\s<>"]+/giu)) {
    let text = match[0].replace(/[.,!?:;'”’]+$/, "");
    for (const [left, right] of [["(", ")"], ["[", "]"], ["{", "}"]]) {
      let extra = text.split(right).length - text.split(left).length;
      while (extra-- > 0 && text.endsWith(right)) text = text.slice(0, -1);
    }
    const authority = text.split("://")[1]?.split(/[/?#]/)[0];
    if (!authority || authority.includes("@") || /[\\\p{Cc}\p{Cf}]/u.test(text)) continue;
    let url: URL;
    try { url = new URL(text); } catch { continue; }
    if (url.username || url.password || !url.hostname || !["https:", "http:"].includes(url.protocol)) continue;
    const path = url.pathname.split("/").filter(Boolean).at(-1) ?? "";
    let title = path;
    try { title = decodeURIComponent(path); } catch { /* Keep malformed escapes literal. */ }
    title = title.replace(/[\p{Cc}\p{Cf}]/gu, " ").replace(/[-_\s]+/g, " ").trim();
    return { url: url.href, origin: url.origin, title: title || "Open website" };
  }
}

export const LinkPreview = memo(function LinkPreview({ body, onError }: {
  body: string;
  onError: (text: string) => void;
}) {
  const link = previewLink(body);
  if (!link) return null;
  function open(url: string) {
    if (isTauri()) {
      void openUrl(url).catch(() => onError("Couldn’t open this link. Copy the message to open it manually."));
    } else {
      window.open(url, "_blank", "noopener,noreferrer");
    }
  }
  return (
    <button className="link-preview" dir="ltr" title={"Open " + link.origin + " in browser"}
      aria-label={"Open " + link.origin + " in browser"} onClick={() => open(link.url)}>
      <span>{link.origin}</span>
      <strong>{link.title}</strong>
      <ExternalLink size={16} aria-hidden="true" />
    </button>
  );
});
