import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "@fontsource/geist/latin-400.css";
import "@fontsource/geist/latin-500.css";
import "@fontsource/geist/latin-600.css";
import "@fontsource/jetbrains-mono/latin-400.css";
import { Prototype } from "./Prototype";
import "./prototype.css";

createRoot(document.getElementById("root")!).render(<StrictMode><Prototype /></StrictMode>);
