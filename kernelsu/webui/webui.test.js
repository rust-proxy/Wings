// Install the test browser once with: npx playwright install chromium --only-shell
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import { preview } from "vite";

let server, browser;
before(async () => {
  server = await preview({ configFile: false, preview: { host: "127.0.0.1", port: 0 } });
  browser = await chromium.launch();
});
after(async () => {
  await browser?.close();
  await server?.close();
});

async function openDashboard(t, { bridge = true, colorScheme = "light" } = {}) {
  const page = await browser.newPage({ viewport: { width: 320, height: 720 }, colorScheme });
  page.setDefaultTimeout(4000);
  const errors = [];
  page.on("pageerror", e => errors.push(e.message));
  page.on("console", msg => {
    if (msg.type() === "error") errors.push(msg.text());
  });
  t.after(async () => {
    await page.close();
    assert.deepEqual(errors, []);
  });
  await page.clock.install();
  await page.clock.pauseAt(new Date(Date.now() + 1000));
  if (bridge) {
    await page.addInitScript(() => {
      window.requests = [];
      window.ksu = { exec: (command, options, callback) => window.requests.push({ command, options, callback }) };
    });
  }
  await page.goto(server.resolvedUrls.local[0]);
  return page;
}

async function reply(page, view, data, error = "") {
  const request = await page.evaluate(() => window.requests.shift());
  assert.equal(request.command, "/data/adb/modules/clash_android_tproxy/diagnostics --" + view);
  assert.equal(request.options, "{}");
  await page.evaluate(({ callback, data, error }) => {
    window[callback](error ? 1 : 0, JSON.stringify(data), error);
  }, { callback: request.callback, data, error });
}

async function checkWidth(page) {
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), page.viewportSize().width);
}

test("overview samples, pause, manual refresh and empty state", async t => {
  const page = await openDashboard(t);
  const connection = {
    metadata: { host: "", destinationIP: "2001:db8::1", destinationPort: 443, network: "tcp" },
    rule: "Match", chains: ["DIRECT"], download: 1024, upload: 100,
  };
  const stats = { downloadTotal: 0, uploadTotal: 0, memory: 1048576, connectionCount: 8, connections: [connection] };
  const cores = [{ pid: 42, uid: 0, stats }, { pid: 43, uid: 0, stats: null, error: "partial error" }];
  await reply(page, "overview", cores);
  await page.getByText("[2001:db8::1]:443").waitFor();
  await page.getByText("partial error").waitFor();
  for (let i = 0; i < 2; i++) {
    await page.clock.runFor(2000);
    stats.downloadTotal += 2048;
    await reply(page, "overview", cores);
  }
  await page.getByRole("img", { name: /速率曲线/ }).waitFor();
  await page.getByText("1.0 KiB/s", { exact: true }).first().waitFor();
  await checkWidth(page);
  const toggle = page.getByRole("switch", { name: "自动刷新" });
  await toggle.click();
  await page.clock.runFor(10000);
  assert.equal(await page.evaluate(() => window.requests.length), 0);
  await page.getByRole("button", { name: "刷新" }).click();
  await reply(page, "overview", []);
  await page.getByText("内核未运行").waitFor();
  await toggle.click();
  await reply(page, "overview", null, "read failed");
  await page.getByText("read failed").waitFor();
});

test("switching tabs discards late samples and preserves per-process diagnostics", async t => {
  const page = await openDashboard(t, { colorScheme: "dark" });
  await page.getByRole("tab", { name: "网络诊断" }).click();
  await reply(page, "overview", []);
  const line = "x".repeat(200);
  await reply(page, "diagnostics", {
    route4: ["9055: lookup 17893"], route6: [],
    processes: [
      { pid: 42, uid: 0, sockets: [{ uid: 0, inode: "123456789", state: "01" }], timeouts: [line] },
      { pid: 43, uid: 0, sockets: [], timeouts: [], log_error: "log error", socket_error: "socket error" },
    ],
  });
  for (const text of ["已建立", "9055: lookup 17893", line, "log error", "socket error"]) {
    await page.getByText(text).waitFor();
  }
  await checkWidth(page);
  await page.clock.runFor(10000);
  assert.equal(await page.evaluate(() => window.requests.length), 0);
  await page.getByRole("tab", { name: "运行总览" }).click();
  await reply(page, "overview", []);
  await page.getByText("内核未运行").waitFor();
});

test("a browser without the KernelSU bridge shows launch instructions", async t => {
  const page = await openDashboard(t, { bridge: false });
  await page.getByText("请从 KernelSU 打开").waitFor();
  await checkWidth(page);
});
