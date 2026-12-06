import { expect, test } from "@playwright/test";

test("inspects both attempts and backoff, then edits a deadline at the boundary", async ({
  page,
}) => {
  await page.goto("/workflows");
  await page.getByRole("link", { name: "Reliability", exact: true }).click();
  await page.getByRole("button", { name: "Use retry example" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await page.getByRole("button", { name: "Analyze critical path" }).click();
  await expect(
    page.getByRole("heading", { name: "Critical path · 80 ms" }),
  ).toBeVisible();
  const row = (name: string) => page.getByRole("button", { name, exact: true });
  await row("Authorize payment · Attempt 1").press("Enter");
  await expect(page.locator(".result-inspector")).toContainText(
    "ACTION_FAILED",
  );
  await row("Authorize payment · Backoff before attempt 2").click();
  await expect(page.locator(".result-inspector")).toContainText("20 ms");
  await row("Authorize payment · Attempt 2").click();
  await expect(page.locator(".result-inspector")).toContainText(
    '"authorized": true',
  );
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByLabel("Inspect node").selectOption("authorize");
  await page.getByLabel("Duration (ms)", { exact: true }).fill("50");
  await page.getByLabel("Maximum attempts").selectOption("1");
  await page.getByLabel("Initial simulated failures").selectOption("0");
  await page.getByLabel("Attempt timeout").fill("50");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.locator(".studio-bar")).toContainText("Succeeded");
  await expect(page.locator(".studio-bar")).toContainText("50 ms");
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByLabel("Inspect node").selectOption("authorize");
  await page.getByLabel("Attempt timeout").fill("49");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.locator(".studio-bar")).toContainText("49 ms");
  await page.getByRole("button", { name: "Analyze critical path" }).click();
  await row("Authorize payment · Attempt 1 · Timed out").click();
  await expect(page.locator(".result-inspector .failure")).toContainText(
    "ATTEMPT_TIMEOUT",
  );
});

test("reopens compensation evidence independently of the source", async ({
  page,
  request,
}) => {
  await page.goto("/workflows?format=3");
  await page.getByRole("button", { name: "New workflow" }).click();
  await page.getByLabel("Starting point").selectOption("payment-reservation");
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await expect(
    page.getByRole("button", { name: "Run simulation" }),
  ).toBeVisible();
  const source = new URL(page.url()).pathname;
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.locator(".studio-bar")).toContainText("162 ms");
  await expect(
    page.getByText("Original failure · Finalize order · ACTION_FAILED"),
  ).toBeVisible();
  await page
    .getByRole("button", { name: "Authorize payment · failed", exact: true })
    .click();
  await expect(page.locator(".result-inspector .failure")).toContainText(
    "COMPENSATION_FAILED",
  );
  await page
    .getByRole("button", { name: "Reserve inventory · succeeded", exact: true })
    .click();
  await expect(page.locator(".result-inspector")).toContainText("5 ms");
  expect(
    (await request.delete("/api/v3" + source + "?expectedRevision=1")).status(),
  ).toBe(204);
  await page.reload();
  await expect(page.getByText("Source deleted")).toBeVisible();
  await expect(page.getByText("Compensation outcome · failed")).toBeVisible();
});

test("upgrades a parallel draft by explicit independent copy", async ({
  page,
  request,
}) => {
  const wf = await (
    await request.post("/api/v2/workflows", {
      data: { name: "Copy QA", exampleId: "order-fulfillment" },
    })
  ).json();
  await page.goto("/workflows/" + wf.id + "?format=2");
  await page.getByRole("button", { name: "Create reliability copy" }).click();
  await expect(page).toHaveURL(/format=3/);
  await page.getByLabel("Inspect node").selectOption("reserve");
  await page.getByLabel("Maximum attempts").selectOption("3");
  await page
    .getByRole("combobox", { name: "Backoff", exact: true })
    .selectOption("exponential");
  await page.getByLabel("Backoff cap").fill("15");
  await page
    .getByRole("combobox", { name: "Compensation", exact: true })
    .selectOption("succeeded");
  await page.getByLabel("Compensation duration").fill("1.0000000000000001");
  await page
    .getByRole("combobox", { name: "Compensation", exact: true })
    .selectOption("failed");
  await expect(
    page.getByRole("button", { name: "Save", exact: true }),
  ).toBeDisabled();
  await expect(
    page.getByRole("button", { name: "Run simulation" }),
  ).toBeDisabled();
  await page.getByLabel("Compensation duration").fill("10");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Saved · r2")).toBeVisible();
  await page.reload();
  await page.getByLabel("Inspect node").selectOption("reserve");
  await expect(page.getByLabel("Backoff cap")).toHaveValue("15");
  expect(
    await (await request.get("/api/v2/workflows/" + wf.id)).json(),
  ).toEqual(wf);
});
