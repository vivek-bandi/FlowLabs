import { test, expect } from "@playwright/test";
test("author, run, inspect and reopen a deleted payment workflow", async ({
  page,
}) => {
  const name = "Payment QA " + Date.now();
  await page.goto("/workflows");
  await page.getByRole("button", { name: "Use payment example" }).click();
  await page.getByLabel("Workflow name").fill(name);
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "Payment approved" }),
  ).toBeVisible();
  const approval = page.url();
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByRole("button", { name: "Run setup" }).click();
  await page.getByLabel("Force action failure").selectOption("authorize");
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByText("FORCED_ACTION_FAILURE", { exact: true }),
  ).toBeVisible();
  await page.getByRole("link", { name: "Open current workflow" }).click();
  await page.getByTestId("tile-authorize").click();
  await page.getByLabel("Fixed output").fill('{"approved":false}');
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Saved · r2")).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(
    page.getByRole("heading", { name: "Payment declined" }),
  ).toBeVisible();
  await page.getByTestId("tile-decision").click();
  await expect(page.getByText("Selected branch")).toBeVisible();
  await page.goto("/workflows");
  await page
    .getByRole("button", { name: "Delete " + name, exact: true })
    .click();
  await page
    .getByRole("button", { name: "Delete workflow", exact: true })
    .click();
  await page.getByRole("link", { name: "Run history", exact: true }).click();
  await expect(page.getByRole("link", { name: new RegExp(name) })).toHaveCount(
    3,
  );
  await page.goto(approval);
  await expect(page.getByText("Source deleted")).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "Payment approved" }),
  ).toBeVisible();
});
test("drag nodes onto a blank canvas and connect their handles", async ({
  page,
}) => {
  await page.goto("/");
  await page.getByRole("button", { name: "New workflow" }).click();
  await page.getByLabel("Workflow name").fill("Canvas QA " + Date.now());
  await page
    .getByRole("button", { name: "Create workflow", exact: true })
    .click();
  const canvas = page.locator(".canvas");
  for (const [name, x] of [
    ["Start", 120],
    ["End", 460],
  ] as const) {
    await page
      .getByRole("button", { name: "Add " + name, exact: true })
      .dragTo(canvas, { targetPosition: { x, y: 180 } });
  }
  const source = await page.locator(".tile.start .source").boundingBox();
  const target = await page.locator(".tile.end .target").boundingBox();
  if (!source || !target) throw Error("Missing connection handle");
  await page.mouse.move(source.x + 4, source.y + 4);
  await page.mouse.down();
  await page.mouse.move(target.x + 4, target.y + 4, { steps: 15 });
  await page.mouse.up();
  await expect(page.getByText("2 nodes · 1 connections")).toBeVisible();
  await page.getByRole("button", { name: "Run simulation" }).click();
  await expect(page.getByText("Succeeded", { exact: true })).toBeVisible();
});
