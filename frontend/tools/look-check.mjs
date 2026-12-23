// Look check: screenshots each built screen next to its design file in docs/ui/screens/, at the artboard size
// given in the design's HTML comment. The app's API answers are stubbed with the designs' own sample data
// (Café Aroma, Table 4), so each pair shows the same content; the real API is exercised by the Playwright flows.
//
// Usage (with `npm run dev` running): node tools/look-check.mjs <part> [screen-name-filter]
// Output (not committed): frontend/screenshots/<part>/<name>.design.png, .app.png and .pair.png (side by side).

import { chromium } from "@playwright/test";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { screens } from "./look-screens.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const designRoot = resolve(here, "../../docs/ui/screens");
const outRoot = resolve(here, "../screenshots");
const app = process.env.APP_URL ?? "http://localhost:5173";
const [part, filter] = process.argv.slice(2);

const chosen = screens.filter((s) => (!part || s.part === part) && (!filter || s.name.includes(filter)));
if (chosen.length === 0) {
  console.error(`No screens for part ${part}`);
  process.exit(1);
}

async function artboard(designFile) {
  const html = await readFile(join(designRoot, designFile), "utf8");
  const m = /Artboard size (\d+)x(\d+)/.exec(html);
  if (!m) throw new Error(`No artboard size in ${designFile}`);
  return { width: Number(m[1]), height: Number(m[2]) };
}

/** Answers /api requests from the screen's stubs: [method, path regex, status, body, headers?]. */
async function stub(page, stubs, context) {
  await page.route(/\/api\/v1\//, async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname + url.search;
    for (let [method, pattern, status, body, headers] of stubs) {
      if (request.method() === method && pattern.test(path)) {
        if (typeof body === "function") body = await body(context);
        const isBlob = body instanceof Buffer;
        return route.fulfill({
          status,
          headers: { "Content-Type": isBlob ? "image/png" : "application/json", ...(headers ?? {}) },
          body: isBlob ? body : body === undefined ? "" : JSON.stringify(body),
        });
      }
    }
    console.warn(`  unstubbed ${request.method()} ${path}`);
    return route.fulfill({ status: 500, contentType: "application/json",
      body: JSON.stringify({ error: "INTERNAL_ERROR", message: "unstubbed in look check" }) });
  });
}

/**
 * Answers the app's WebSocket (/ws) with a tiny STOMP server: it accepts the connection and, when a topic is
 * subscribed, sends the screen's `pushes` for it. With `ws: "drop"` every connection is closed at once, so the
 * app shows its connection-lost banner.
 */
async function fakeStomp(page, screen) {
  await page.routeWebSocket(/\/ws$/, (ws) => {
    if (screen.ws === "drop") {
      ws.close();
      return;
    }
    ws.onMessage((raw) => {
      for (const frame of String(raw).split("\0")) {
        const [head] = frame.split("\n\n");
        const lines = head.split("\n").filter(Boolean);
        const command = lines[0];
        const header = (name) => lines.find((l) => l.startsWith(name + ":"))?.slice(name.length + 1);
        if (command === "CONNECT" || command === "STOMP") {
          ws.send("CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0");
        } else if (command === "SUBSCRIBE") {
          const destination = header("destination");
          for (const push of (screen.pushes ?? []).filter(([d]) => d.test(destination)).map(([, p]) => p)) {
            setTimeout(() => ws.send(`MESSAGE\ndestination:${destination}\nsubscription:${header("id")}\n`
              + `message-id:${Math.random()}\ncontent-type:application/json\n\n${JSON.stringify(push)}\0`), 100);
          }
        }
      }
    });
  });
}

const browser = await chromium.launch();
try {
  for (const screen of chosen) {
    const size = await artboard(screen.design);
    const dir = join(outRoot, screen.part);
    await mkdir(dir, { recursive: true });

    const designPage = await browser.newPage({ viewport: size });
    await designPage.goto(pathToFileURL(join(designRoot, screen.design)).href);
    await designPage.evaluate(() => document.fonts.ready);
    await designPage.waitForTimeout(300);
    const designPng = await designPage.screenshot();
    await designPage.close();

    const context = await browser.newContext({ viewport: size, colorScheme: screen.colorScheme ?? "light",
      timezoneId: "Asia/Kolkata" });
    const page = await context.newPage();
    await fakeStomp(page, screen);
    if (screen.session) {
      await page.addInitScript((s) => {
        for (const [k, v] of Object.entries(s)) sessionStorage.setItem(k, v);
      }, screen.session);
    }
    await stub(page, screen.stubs ?? [], { browser, designRoot });
    await page.goto(app + screen.path);
    if (screen.steps) await screen.steps(page);
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(screen.wait ?? 400);
    const appPng = await page.screenshot();
    await context.close();

    await writeFile(join(dir, `${screen.name}.design.png`), designPng);
    await writeFile(join(dir, `${screen.name}.app.png`), appPng);

    const pairPage = await browser.newPage({ viewport: { width: size.width * 2 + 48, height: size.height + 40 } });
    const img = (png) => `data:image/png;base64,${png.toString("base64")}`;
    await pairPage.setContent(`<body style="margin:0;background:#888;font:12px sans-serif;color:#fff">
      <div style="display:flex;gap:16px;padding:8px 16px">
        <div><div>design: ${screen.design}</div><img src="${img(designPng)}" style="display:block;outline:1px solid #000"></div>
        <div><div>app: ${screen.path}</div><img src="${img(appPng)}" style="display:block;outline:1px solid #000"></div>
      </div></body>`);
    await pairPage.screenshot({ path: join(dir, `${screen.name}.pair.png`), fullPage: true });
    await pairPage.close();
    console.log(`${screen.part}/${screen.name}`);
  }
} finally {
  await browser.close();
}
