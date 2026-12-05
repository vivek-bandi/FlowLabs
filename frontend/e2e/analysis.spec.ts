import { test, expect } from "@playwright/test";

test("explains bottlenecks and ties across revisions and retains the deleted source's timeline", async ({
  page,
  request,
}) => {
  await page.goto("/workflows?format=2");
  await page.getByRole("button", { name: "Use fulfillment example" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await expect(
    page.getByRole("button", { name: "Run simulation" }),
  ).toBeVisible();
  const source = new URL(page.url()).pathname;
  async function simulate(duration: number) {
    await page.getByRole("button", { name: "Run simulation" }).click();
    await page.getByRole("button", { name: "Analyze critical path" }).click();
    await expect(
      page.getByRole("heading", {
        name: "Critical path · " + duration + " ms",
      }),
    ).toBeVisible();
  }
  async function change(id: string, ms: number) {
    await page.getByLabel("Inspect node").selectOption(id);
    await page.getByLabel("Duration (ms)").fill(String(ms));
  }
  const row = (name: string) =>
    page
      .getByRole("row")
      .filter({ has: page.getByRole("button", { name, exact: true }) });
  await simulate(150);
  const first = page.url(),
    analysisPath = "/api/v2" + new URL(first).pathname + "/analysis";
  const original = await (await request.get(analysisPath)).json();
  await expect(row("Authorize payment")).toContainText("completed · Critical");
  await expect(row("Reserve inventory")).not.toContainText("Critical");
  const join = page.getByRole("button", {
    name: "Ready to fulfill",
    exact: true,
  });
  await join.press("Enter");
  await expect(
    page.getByText("inventory arrived at 100 ms · 40 ms slack"),
  ).toBeVisible();
  await expect(
    page.getByText(
      "payment arrived at 140 ms · 0 ms slack · determined release",
    ),
  ).toBeVisible();
  await expect(page.locator(".result-inspector")).toContainText(
    "Ready to fulfill",
  );
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await change("reserve", 60);
  await simulate(150);
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await change("reserve", 80);
  await change("authorize", 100);
  await simulate(130);
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await change("authorize", 80);
  await simulate(110);
  await expect(row("Authorize payment")).toContainText("completed · Critical");
  await expect(row("Reserve inventory")).toContainText("completed · Critical");
  await join.click();
  await expect(
    page.locator(".join-detail li").filter({ hasText: "determined release" }),
  ).toHaveCount(2);
  expect(
    (await request.delete("/api/v2" + source + "?expectedRevision=4")).status(),
  ).toBe(204);
  await page.goto(first);
  await expect(page.getByText("Source deleted")).toBeVisible();
  await page.getByRole("button", { name: "Analyze critical path" }).click();
  await join.press("Enter");
  await expect(
    page.getByText("inventory arrived at 100 ms · 40 ms slack"),
  ).toBeVisible();
  expect(await (await request.get(analysisPath)).json()).toEqual(original);
});

test("failure analysis includes elapsed cancelled work and excludes the unreleased join", async ({
  page,
  request,
}) => {
  const create = await request.post("/api/v2/workflows", {
    data: { name: "Failure timing QA", exampleId: "order-fulfillment" },
  });
  expect(create.status()).toBe(201);
  const wf = await create.json();
  const submit = await request.post("/api/v2/workflows/" + wf.id + "/runs", {
    data: {
      expectedRevision: 1,
      runId: crypto.randomUUID(),
      input: {},
      failActionId: "reserve",
    },
  });
  expect(submit.status()).toBe(201);
  const run = await submit.json();
  await page.goto("/runs/" + run.id + "?format=2");
  await page.getByRole("button", { name: "Analyze critical path" }).click();
  await expect(
    page.getByRole("heading", { name: "Critical path · 100 ms" }),
  ).toBeVisible();
  await page
    .getByRole("button", {
      name: "Authorize payment · 20–100 ms · cancelled",
      exact: true,
    })
    .click();
  await expect(page.locator(".result-inspector")).toContainText(
    "Cancelled after a sibling failed.",
  );
  await expect(
    page.getByRole("button", { name: "Ready to fulfill", exact: true }),
  ).toHaveCount(0);
});
