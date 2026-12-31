import { useEffect, useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";

const preference = "brotalk.close-to-tray";

export function useBackground(signedIn: boolean, inCall: boolean, onQuit: () => Promise<void>) {
  const [enabled, setEnabled] = useState(() => {
    try { return localStorage.getItem(preference) !== "off"; }
    catch { return true; }
  });
  const [available, setAvailable] = useState<boolean>();
  const [temporary, setTemporary] = useState(false);

  useEffect(() => {
    if (!isTauri()) return;
    let disposed = false;
    const update = (ready: boolean) => { if (!disposed) setAvailable(ready); };
    void invoke<boolean>("set_background_mode", { signedIn, enabled, inCall })
      .then(update, () => update(false));
    return () => { disposed = true; };
  }, [enabled, signedIn, inCall]);

  useEffect(() => {
    if (!isTauri() || !signedIn) return;
    let disposed = false;
    let closing = false;
    const unlisten = listen("brotalk-quit", () => {
      if (disposed || closing) return;
      closing = true;
      void onQuit().finally(() => invoke("finish_quit")).catch(() => console.warn("BroTalk: quit incomplete"));
    }).catch(() => { console.warn("BroTalk: quit listener unavailable"); return undefined; });
    return () => {
      disposed = true;
      void unlisten.then(remove => remove?.());
    };
  }, [signedIn, onQuit]);

  if (!isTauri()) return null;
  function toggle() {
    setEnabled(!enabled);
    try {
      localStorage.setItem(preference, enabled ? "off" : "on");
      setTemporary(false);
    } catch { setTemporary(true); }
  }
  return <>
    <h3>Background activity</h3>
    {available === false ? (
      <p role="status">System tray unavailable. Minimize BroTalk to keep it running.</p>
    ) : <>
      <button className="tray-setting" type="button" role="switch" aria-checked={enabled}
        aria-describedby="tray-help" disabled={!available} onClick={toggle}>
        Keep running when I close the window
        <span aria-hidden="true" />
      </button>
      <p id="tray-help">{enabled
        ? "Calls and screen sharing continue in the system tray. Right-click the BroTalk icon to quit."
        : "Closing BroTalk ends your call and stops alerts. Minimize it to stay connected."}</p>
      {temporary && <p role="status">This setting will last until BroTalk quits.</p>}
    </>}
  </>;
}
