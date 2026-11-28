import { test, expect } from "@playwright/test";

test("fulfillment overlaps inventory and payment and cancels in-flight work on failure", async ({
  page,
}) => {
  await page.goto("/workflows");
  await page.getByRole("link", { name: "Parallel", exact: true }).click();
  await page.getByRole("button", { name: "Use fulfillment example" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await page.getByLabel("Inspect node").selectOption("dispatch");
  await expect(page.getByLabel("Paired Join")).toHaveValue("ready");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "Order fulfilled" }),
  ).toBeVisible();
  await expect(page.locator(".studio-bar")).toContainText("150 ms");
  await page
    .locator(".event")
    .filter({ hasText: "node entered" })
    .filter({ hasText: "Ready to fulfill" })
    .click();
  await expect(page.locator(".timeline .panel-title")).toContainText("140 ms");
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByRole("button", { name: "Run setup" }).click();
  await page.getByLabel("Force action failure").selectOption("reserve");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.locator(".studio-bar")).toContainText("100 ms");
  await page.locator(".event").filter({ hasText: "node cancelled" }).click();
  await expect(
    page.getByText("Cancelled after a sibling failed."),
  ).toBeVisible();
  await expect(
    page.locator(".event").filter({ hasText: "Ready to fulfill" }),
  ).toHaveCount(0);
});

test("creates and connects a named fork with two direct arrivals", async ({
  page,
}) => {
  await page.goto("/workflows?format=2");
  await page.getByRole("button", { name: "New workflow" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  for (const kind of ["Start", "Fork", "Join", "End"])
    await page
      .getByRole("button", { name: "Add " + kind, exact: true })
      .click();
  const inspect = page.getByLabel("Inspect node");
  await inspect.selectOption({ label: "Start" });
  await page.getByLabel("next destination").selectOption({ label: "Fork" });
  await inspect.selectOption({ label: "Fork" });
  await page.getByLabel("Branch 1", { exact: true }).fill("inventory");
  await page.getByLabel("Branch 2", { exact: true }).fill("charge");
  await page.getByLabel("Paired Join").selectOption({ label: "Join" });
  await page
    .getByLabel("inventory destination")
    .selectOption({ label: "Join" });
  await page.getByLabel("charge destination").selectOption({ label: "Join" });
  await inspect.selectOption({ label: "Join" });
  await page.getByLabel("next destination").selectOption({ label: "End" });
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Ready to run")).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "End", exact: true }),
  ).toBeVisible();
  await expect(page.locator(".studio-bar")).toContainText("0 ms");
});

test("explicit upgrade preserves the sequential source and its old run link", async ({
  page,
  request,
}) => {
  await page.goto("/workflows");
  await page.getByRole("button", { name: "Use payment example" }).click();
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "Payment approved" }),
  ).toBeVisible();
  const original = page.url();
  await page.getByRole("link", { name: "Open current workflow" }).click();
  const path = new URL(page.url()).pathname;
  const before = await (await request.get("/api/v1" + path)).json();
  await page.getByRole("button", { name: "Create parallel copy" }).click();
  await expect(page.getByRole("button", { name: "Add Fork" })).toBeVisible();
  expect(new URL(page.url()).pathname).not.toBe(path);
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "Payment approved" }),
  ).toBeVisible();
  await expect(page.getByText(/Revision 1 · Engine 2/)).toBeVisible();
  expect(await (await request.get("/api/v1" + path)).json()).toEqual(before);
  await page.goto(original);
  await expect(page.getByText(/Revision 1 · Engine 1/)).toBeVisible();
});
