import { createRoot } from "react-dom/client";
import { Library, History } from "./Library";
import { Editor } from "./Editor";
import { Result } from "./Result";
import { Remote, Shell } from "./shared";
import type { Run, Workflow } from "./model";
import "./style.css";
const [, section, id] = window.location.pathname.split("/");
const history = section === "runs";
createRoot(document.getElementById("root")!).render(
  <Shell area={history ? "history" : "workflows"}>
    {history ? (
      id ? (
        <Remote<Run> path={"/runs/" + id}>
          {(run) => <Result run={run} />}
        </Remote>
      ) : (
        <History />
      )
    ) : id ? (
      <Remote<Workflow> path={"/workflows/" + id}>
        {(workflow) => <Editor initial={workflow} />}
      </Remote>
    ) : (
      <Library />
    )}
  </Shell>,
);
