import React from "react";
import { createRoot } from "react-dom/client";
import App from "./App";
import { restoreTheme } from "./appearance";
import "./style.css";
restoreTheme();
createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
