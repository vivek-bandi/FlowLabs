import { useEffect, useState, type ReactNode } from "react";
import {
  Braces,
  CheckCircle2,
  ChevronRight,
  CircleStop,
  Clock3,
  GitBranch,
  GitFork,
  GitMerge,
  History,
  Layers2,
  Moon,
  Play,
  Sun,
  Workflow as FlowIcon,
  XCircle,
} from "lucide-react";
import { api, studioLink } from "./api";
import { message, type Kind, type Status } from "./model";
export const icons = {
  fork: GitFork,
  join: GitMerge,
  start: Play,
  action: Braces,
  condition: GitBranch,
  delay: Clock3,
  end: CircleStop,
};
export function KindIcon({ kind }: { kind: Kind }) {
  const Icon = icons[kind];
  return (
    <span className={"kind-icon " + kind}>
      <Icon size={16} />
    </span>
  );
}
export function StatusLabel({ status }: { status: Status }) {
  const Icon = status === "failed" ? XCircle : CheckCircle2;
  return (
    <span className={"status " + status}>
      <Icon size={13} />
      {status === "failed" ? "Failed" : "Succeeded"}
    </span>
  );
}
export function Shell({
  children,
  area,
}: {
  children: ReactNode;
  area: "workflows" | "history";
}) {
  const [dark, setDark] = useState(
    () => localStorage.getItem("flowlab-theme") === "dark",
  );
  useEffect(() => {
    document.documentElement.dataset.theme = dark ? "dark" : "light";
    localStorage.setItem("flowlab-theme", dark ? "dark" : "light");
  }, [dark]);
  return (
    <>
      <header className="global">
        <a className="brand" href={studioLink("/workflows")}>
          <span className="mark">
            <FlowIcon size={20} />
          </span>
          FlowLab
        </a>
        <span className="brand-divider" />
        <nav>
          <a
            className={area === "workflows" ? "active" : ""}
            href={studioLink("/workflows")}
          >
            <Layers2 size={15} />
            Workflows
          </a>
          <a
            className={area === "history" ? "active" : ""}
            href={studioLink("/runs")}
          >
            <History size={15} />
            Run history
          </a>
        </nav>
        <div className="spacer" />
        <span className="local">
          <i /> Local workspace
        </span>
        <button
          className="icon-btn"
          aria-label="Toggle theme"
          onClick={() => setDark(!dark)}
        >
          {dark ? <Sun size={17} /> : <Moon size={17} />}
        </button>
      </header>
      {children}
    </>
  );
}
export function Remote<T>({
  path,
  children,
}: {
  path: string;
  children: (data: T) => ReactNode;
}) {
  const [data, setData] = useState<T | null>(null),
    [error, setError] = useState(""),
    [attempt, retry] = useState(0);
  useEffect(() => {
    let live = true;
    setError("");
    setData(null);
    api<T>(path)
      .then((r) => {
        if (live) setData(r);
      })
      .catch((e) => {
        if (live) setError(message(e));
      });
    return () => {
      live = false;
    };
  }, [path, attempt]);
  if (error)
    return (
      <div className="empty" role="alert">
        <h2>Couldn’t open this view</h2>
        <p>{error}</p>
        <button onClick={() => retry(attempt + 1)}>Retry</button>{" "}
        <a href={studioLink("/workflows")}>Open library</a>
      </div>
    );
  return data === null ? (
    <div className="empty" role="status">
      Loading workspace…
    </div>
  ) : (
    <>{children(data)}</>
  );
}
export function Crumb({
  title,
  history = false,
}: {
  title: string;
  history?: boolean;
}) {
  return (
    <div className="crumb">
      <a href={studioLink(history ? "/runs" : "/workflows")}>
        {history ? "Run history" : "Workflows"}
      </a>
      <ChevronRight size={13} />
      {title}
    </div>
  );
}
