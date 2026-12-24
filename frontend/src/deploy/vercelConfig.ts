/**
 * Checks the Vercel deployment settings (DR-052) before a Vercel build, so a wrong backend address fails the
 * build instead of a live sign-in. Plain TypeScript with no imports: run by Node (tools/check-deploy-config.mjs)
 * and by Vitest.
 *
 * vercel.json cannot read environment variables in a destination, so the Render address is written in its
 * /api route and must match VITE_WS_URL, the address the browser opens the WebSocket on. The /api route also
 * sets the trusted-proxy header from TRUSTED_PROXY_SECRET (DR-056).
 */
export const PLACEHOLDER_HOST = "REPLACE-WITH-RENDER-SERVICE.onrender.com";

interface Rewrite {
  source?: unknown;
  destination?: unknown;
}

interface Transform {
  type?: unknown;
  op?: unknown;
  target?: { key?: unknown };
  args?: unknown;
  env?: unknown;
}

interface Route {
  src?: unknown;
  dest?: unknown;
  transforms?: Transform[];
}

export const PROXY_SECRET_HEADER = "X-TableTap-Proxy-Secret";

export function checkDeployConfig(vercel: unknown, env: { VITE_WS_URL?: string }): string[] {
  const problems: string[] = [];
  const config = vercel as { rewrites?: Rewrite[]; routes?: Route[] };
  const rewrites = config?.rewrites ?? [];
  const routes = config?.routes ?? [];
  const apiRoute = routes.find((r) => r.src === "/api/(.*)");
  const fallbackIndex = rewrites.findIndex((r) => r.source === "/(.*)" && r.destination === "/index.html");

  let apiHost: string | null = null;
  if (!apiRoute) {
    problems.push('vercel.json: no route for "/api/(.*)" to the backend');
  } else {
    const destination = String(apiRoute.dest ?? "");
    const match = /^https:\/\/([^/]+)\/api\/\$1$/.exec(destination);
    if (!match) {
      problems.push(`vercel.json: the /api route must go to https://<backend host>/api/$1, not "${destination}"`);
    } else if (match[1] === PLACEHOLDER_HOST) {
      problems.push("vercel.json: replace REPLACE-WITH-RENDER-SERVICE with the Render service's address (docs/DEPLOY.md)");
    } else {
      apiHost = match[1];
    }
    const secret = (apiRoute.transforms ?? []).find((t) => t.type === "request.headers" && t.op === "set"
      && t.target?.key === PROXY_SECRET_HEADER);
    if (!secret || secret.args !== "$TRUSTED_PROXY_SECRET" || !Array.isArray(secret.env)
      || !secret.env.includes("TRUSTED_PROXY_SECRET")) {
      problems.push(`vercel.json: the /api route must set ${PROXY_SECRET_HEADER} from $TRUSTED_PROXY_SECRET (DR-056)`);
    }
  }
  if (rewrites.some((r) => typeof r.source === "string" && r.source.startsWith("/api"))) {
    problems.push("vercel.json: /api belongs in routes only (a second /api rewrite would bypass the secret header)");
  }
  if (fallbackIndex < 0) {
    problems.push('vercel.json: no SPA fallback ("/(.*)" to "/index.html"), so deep links would 404');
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
