import { useEffect, useState } from "react";
import { getCurrentWindow, LogicalSize } from "@tauri-apps/api/window";

// Reuse the existing call window. There is no second WebView, second media
// session or interaction with the game process. Serialize native transitions
// so hang-up during entry can't leave a later call pinned or undersized.
let transition = Promise.resolve();

async function enterOverlay() {
  const win = getCurrentWindow();
  const maximized = await win.isMaximized();
  if (maximized) await win.unmaximize();
  let size: Awaited<ReturnType<typeof win.innerSize>> | undefined;
  let position: Awaited<ReturnType<typeof win.outerPosition>> | undefined;
  async function restore() {
    // Attempt every step even if the monitor or DPI changed during the call.
    let failed = false;
    const attempt = async (operation: Promise<void>) => {
      try { await operation; } catch { failed = true; }
    };
    await attempt(win.setAlwaysOnTop(false));
    await attempt(win.setResizable(true));
    await attempt(win.setDecorations(true));
    await attempt(win.setMinSize(new LogicalSize(760, 560)));
    if (position) await attempt(win.setPosition(position));
    if (size) await attempt(win.setSize(size));
    if (maximized) await attempt(win.maximize());
    if (failed) throw Error("Couldn’t fully restore the window. Restart BroTalk to reset its size.");
  }
  try {
    size = await win.innerSize();
    position = await win.outerPosition();
    const compact = new LogicalSize(392, 104);
    await win.setMinSize(compact);
    await win.setDecorations(false);
    await win.setSize(compact);
    await win.setResizable(false);
    await win.setAlwaysOnTop(true);
    return restore;
  } catch (error) {
    await restore();
    throw error;
  }
}

export function useGameOverlay(active: boolean, onError: (text: string) => void) {
  const [enabled, setEnabled] = useState(false);
  useEffect(() => {
    if (!enabled || !active) return;
    let disposed = false;
    let restore: (() => Promise<void>) | undefined;
    transition = transition.then(async () => {
      if (disposed) return;
      try {
        restore = await enterOverlay();
      } catch {
        if (!disposed) {
          setEnabled(false);
          onError("Couldn’t open the game overlay. The call is still active.");
        }
      }
    });
    const escape = (event: KeyboardEvent) => {
      if (event.key === "Escape") setEnabled(false);
    };
    const reset = () => setEnabled(false);
    window.addEventListener("keydown", escape);
    window.addEventListener("brotalk-session-expired", reset);
    window.addEventListener("brotalk-restore", reset);
    return () => {
      disposed = true;
      window.removeEventListener("keydown", escape);
      window.removeEventListener("brotalk-session-expired", reset);
      window.removeEventListener("brotalk-restore", reset);
      transition = transition.then(async () => {
        try { await restore?.(); }
        catch (error) { onError((error as Error).message); }
      });
    };
  }, [enabled, active, onError]);
  return { enabled: active && enabled, setEnabled };
}

export function dragOverlay() {
  void getCurrentWindow().startDragging().catch(() => {});
}
