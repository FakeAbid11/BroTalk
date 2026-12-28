import { useState } from "react";
import { Check } from "lucide-react";

const themes = { dark: "Dark", onyx: "Onyx" } as const;
type Theme = keyof typeof themes;
const storageKey = "brotalk.theme";

function applyTheme(theme: Theme) {
  const root = document.documentElement;
  root.dataset.theme = theme;
  const color = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]');
  if (color) color.content = getComputedStyle(root).getPropertyValue("--rail").trim();
}

export function restoreTheme() {
  let theme: Theme = "dark";
  try {
    if (localStorage.getItem(storageKey) === "onyx") theme = "onyx";
  } catch {
    // Restricted WebViews can still change appearance for this session.
  }
  applyTheme(theme);
}

export function Appearance() {
  const [theme, setTheme] = useState<Theme>(() => document.documentElement.dataset.theme === "onyx" ? "onyx" : "dark");
  const [temporary, setTemporary] = useState(false);
  function choose(next: Theme) {
    applyTheme(next);
    setTheme(next);
    try {
      localStorage.setItem(storageKey, next);
      setTemporary(false);
    } catch {
      setTemporary(true);
    }
  }
  return (
    <>
      <h3>Appearance</h3>
      <fieldset className="theme-options">
        <legend>Theme</legend>
        {(Object.keys(themes) as Theme[]).map((value) => (
          <label className="theme-option" key={value}>
            <input type="radio" name="theme" value={value} checked={theme === value}
              onChange={() => choose(value)} />
            <span className="theme-preview" data-preview={value} aria-hidden="true">
              <span /><span />
            </span>
            <span className="theme-caption">
              {themes[value]}
              {theme === value && <Check size={16} aria-hidden="true" />}
            </span>
          </label>
        ))}
      </fieldset>
      {temporary && <p role="status">Couldn’t save the theme. It will last until you close BroTalk.</p>}
    </>
  );
}
