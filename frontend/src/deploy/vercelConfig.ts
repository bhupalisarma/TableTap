/**
 * Checks the Vercel deployment settings (DR-052) before a Vercel build, so a wrong backend address fails the
 * build instead of a live sign-in. Plain TypeScript with no imports: run by Node (tools/check-deploy-config.mjs)
 * and by Vitest.
 *
 * vercel.json cannot read environment variables, so the Render address is written in its /api rewrite and
 * must match VITE_WS_URL, the address the browser opens the WebSocket on.
 */
export const PLACEHOLDER_HOST = "REPLACE-WITH-RENDER-SERVICE.onrender.com";

interface Rewrite {
  source?: unknown;
  destination?: unknown;
}

export function checkDeployConfig(vercel: unknown, env: { VITE_WS_URL?: string }): string[] {
  const problems: string[] = [];
  const rewrites = ((vercel as { rewrites?: Rewrite[] })?.rewrites ?? []) as Rewrite[];
  const apiIndex = rewrites.findIndex((r) => r.source === "/api/:path*");
  const fallbackIndex = rewrites.findIndex((r) => r.source === "/(.*)" && r.destination === "/index.html");

  let apiHost: string | null = null;
  if (apiIndex < 0) {
    problems.push('vercel.json: no rewrite for "/api/:path*" to the backend');
  } else {
    const destination = String(rewrites[apiIndex].destination ?? "");
    const match = /^https:\/\/([^/]+)\/api\/:path\*$/.exec(destination);
    if (!match) {
      problems.push(`vercel.json: the /api rewrite must go to https://<backend host>/api/:path*, not "${destination}"`);
    } else if (match[1] === PLACEHOLDER_HOST) {
      problems.push("vercel.json: replace REPLACE-WITH-RENDER-SERVICE with the Render service's address (docs/DEPLOY.md)");
    } else {
      apiHost = match[1];
    }
  }
  if (fallbackIndex < 0) {
    problems.push('vercel.json: no SPA fallback ("/(.*)" to "/index.html"), so deep links would 404');
  } else if (apiIndex > fallbackIndex) {
    problems.push("vercel.json: the /api rewrite must come before the SPA fallback (the first match wins)");
  }

  const ws = env.VITE_WS_URL?.trim();
  if (!ws) {
    problems.push("VITE_WS_URL is not set (e.g. wss://<backend host>/ws)");
  } else {
    const match = /^wss:\/\/([^/]+)\/ws\/?$/.exec(ws);
    if (!match) {
      problems.push(`VITE_WS_URL must be wss://<backend host>/ws, not "${ws}"`);
    } else if (apiHost && match[1] !== apiHost) {
      problems.push(`VITE_WS_URL (${match[1]}) and the /api rewrite (${apiHost}) point at different backends`);
    }
  }
  return problems;
}
