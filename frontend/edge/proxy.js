export async function proxy(request, env) {
  if (!env.API_ORIGIN || !env.AEGISTRACE_EDGE_TOKEN) {
    return new Response('Proxy is not configured', { status: 503 });
  }
  const origin = new URL(env.API_ORIGIN);
  if (origin.protocol !== 'https:' || origin.username || origin.password || origin.pathname !== '/') {
    return new Response('Invalid API origin', { status: 503 });
  }
  const source = new URL(request.url);
  const target = new URL(source.pathname + source.search, origin);
  const headers = new Headers(request.headers);
  headers.delete('X-AegisTrace-Edge-Token');
  headers.delete('X-Real-IP');
  headers.delete('X-Forwarded-For');
  if (request.headers.get('CF-Connecting-IP')) {
    headers.set('X-Real-IP', request.headers.get('CF-Connecting-IP'));
  }
  headers.set('X-AegisTrace-Edge-Token', env.AEGISTRACE_EDGE_TOKEN);
  const upstream = new Request(target, { method: request.method, headers,
    body: request.body, redirect: 'manual', duplex: 'half' });
  return fetch(upstream);
}
