import { useEffect, useRef, useState } from "react";
import { getVersion } from "@tauri-apps/api/app";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { bindSessionApi, isSessionCurrent, serviceUrl, sessionRevision } from "./api";
import { downloadUpdate, parseUpdate } from "./updates";

const interval = 6 * 60 * 60 * 1000;
type Staged = { version: string; sha256: string };

export function useUpdates(signedIn: boolean, inCall: boolean) {
  const owner = signedIn && isTauri() ? sessionRevision() : null;
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const [later, setLater] = useState("");
  const [staged, setStaged] = useState<Staged>();
  const [attempt, setAttempt] = useState(0);
  const due = useRef(0);
  const installing = useRef(false);

  useEffect(() => {
    due.current = 0;
    setStatus("");
    setStaged(undefined);
    setLater("");
    setBusy(false);
    setFailed(false);
    installing.current = false;
  }, [owner]);

  useEffect(() => {
    if (owner === null || inCall) return;
    const request = bindSessionApi();
    const controller = new AbortController();
    const { signal } = controller;
    const current = () => !signal.aborted && isSessionCurrent(owner) && !installing.current;
    let timer: ReturnType<typeof setTimeout>;
    async function check() {
      if (!current()) return;
      setBusy(true);
      setFailed(false);
      setStatus("Checking for updates…");
      try {
        const installed = await getVersion();
        if (!current()) return;
        const reply = await request("update", { platform: "windows", version: installed }, { signal });
        if (!current()) return;
        const update = parseUpdate(reply, installed, serviceUrl);
        if (!update) {
          setStaged(undefined);
          setStatus("BroTalk is up to date.");
        } else {
          const { version, sha256, signature } = update;
          if (staged?.version !== version || staged.sha256 !== sha256) {
            setStatus(`Downloading BroTalk ${version}…`);
            const bytes = await downloadUpdate(update, signal, percent => {
              if (current()) setStatus(percent === 100 ? "Verifying update…" : `Downloading BroTalk ${version} · ${percent}%`);
            });
            if (!current()) return;
            // Native code checks the pinned signature before staging and again at launch.
            await invoke("stage_update", bytes, { headers: { "x-version": version, "x-signature": signature } });
            if (!current()) return;
            setStaged({ version, sha256 });
          }
          setStatus(`BroTalk ${version} is ready. Save your work before installing.`);
        }
      } catch {
        if (current()) {
          setFailed(true);
          setStatus("Couldn’t check or verify the update. Try again when connected.");
        }
      } finally {
        // Interrupted checks stay due and resume as soon as the call ends.
        if (current()) {
          due.current = Date.now() + interval;
          setBusy(false);
          timer = setTimeout(check, interval);
        }
      }
    }
    timer = setTimeout(check, Math.max(0, due.current - Date.now()));
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [owner, inCall, attempt, staged]);

  if (owner === null) return null;
  function retry() {
    due.current = 0;
    setAttempt(n => n + 1);
  }
  async function install() {
    if (owner === null || !isSessionCurrent(owner) || !staged || inCall || busy || installing.current) return;
    installing.current = true;
    setBusy(true);
    setStatus("Opening installer…");
    try {
      await invoke("install_update", { version: staged.version });
    } catch {
      if (isSessionCurrent(owner)) {
        installing.current = false;
        setBusy(false);
        setStaged(undefined);
        setFailed(true);
        setStatus("Couldn’t open the installer. Retry to download a fresh copy.");
      }
    }
  }
  return {
    status: inCall ? "Updates resume after your call." : status || "Checking for updates…",
    available: !inCall && !busy && !failed ? staged?.version : undefined,
    disabled: inCall || busy,
    dismissed: later === staged?.version,
    dismiss: () => setLater(staged?.version ?? ""),
    failed, retry, install,
  };
}
