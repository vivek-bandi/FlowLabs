import { expect, test } from "@playwright/test";
test("saves a seeded experiment, compares a new action and reproduces deleted-source evidence", async ({
  page,
  request,
}) => {
  await page.goto("/workflows?format=3");
  await page.getByRole("button", { name: "Use retry example" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await page.getByRole("button", { name: "Run setup" }).click();
  const source = new URL(page.url()).pathname;
  await page.getByRole("button", { name: "New scenario" }).click();
  await page.getByLabel("Scenario name").fill("Intermittent payment latency");
  await page
    .getByRole("combobox", { name: "Outcome override" })
    .selectOption("succeeded");
  await page.getByLabel("Minimum sampled duration").fill("20");
  await page.getByLabel("Maximum sampled duration").fill("120");
  await page.getByRole("button", { name: "Save scenario" }).click();
  await page.getByLabel("Experiment seed").fill("BAD");
  await expect(
    page.getByRole("button", { name: "Run simulation" }),
  ).toBeDisabled();
  await page.getByLabel("Experiment seed").fill("0011223344556677");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.locator(".studio-bar")).toContainText("47 ms");
  const original = page.url(),
    record = "/api/v3" + new URL(original).pathname;
  const baseline = await (await request.get(record)).json();
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByRole("button", { name: "Run setup" }).click();
  await page
    .getByLabel("Saved scenario")
    .selectOption(baseline.experiment.scenarioId);
  await page.getByRole("button", { name: "Edit scenario" }).click();
  await page.getByLabel("Fixed duration").fill("500");
  await page.getByRole("button", { name: "Save scenario" }).click();
  await expect(
    page.getByLabel("Saved scenario").locator("option:checked"),
  ).toContainText("r2");
  await page.getByRole("button", { name: "Delete scenario" }).click();
  await expect(page.getByLabel("Saved scenario")).toHaveValue("");

  const wf = baseline.workflow;
  const graph = wf.definition;
  graph.nodes.push({
    id: "extra",
    type: "action",
    label: "Audit order",
    position: { x: 100, y: 50 },
    config: { outcome: "succeeded", durationMs: 11 },
  });
  graph.edges[0].target = "extra";
  graph.edges.push({
    id: "audit-payment",
    source: "extra",
    sourcePort: "next",
    target: "authorize",
  });
  const saved = await request.put("/api/v3" + source, {
    data: { name: wf.name, expectedRevision: 1, definition: graph },
  });
  expect(saved.status()).toBe(200);
  expect(
    (await request.delete("/api/v3" + source + "?expectedRevision=2")).status(),
  ).toBe(204);

  await page.goto(original);
  await expect(page.getByText("Source deleted")).toBeVisible();
  await page.getByLabel("Compare with revision").selectOption("2");
  await page.getByRole("button", { name: "Run comparison" }).click();
  await expect(
    page.getByRole("heading", { name: "Revision comparison" }),
  ).toBeVisible();
  await expect(page.getByText("Duration change · +11 ms")).toBeVisible();
  await expect(
    page.getByRole("row").filter({ hasText: "Audit order extra" }),
  ).toContainText("Added · unpaired");
  await page.reload();
  await expect(
    page.getByRole("link", { name: "Open revision 2 run" }),
  ).toBeVisible();
  await page.getByRole("link", { name: "Open revision 1 run" }).click();
  await page.getByRole("button", { name: "Reproduce this run" }).click();
  await expect(page).not.toHaveURL(original);
  await expect(page.locator(".studio-bar")).toContainText("47 ms");
  const copy = await (
    await request.get("/api/v3" + new URL(page.url()).pathname)
  ).json();
  expect(copy.experiment).toEqual(baseline.experiment);
  expect(copy.trace).toEqual(baseline.trace);
});
