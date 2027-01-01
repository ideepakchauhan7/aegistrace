import { proxy } from './proxy.js';

export default {
  fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path.startsWith('/api/') || path === '/mcp'
      || path.startsWith('/oauth2/') || path.startsWith('/login/oauth2/')) {
      return proxy(request, env);
    }
    return env.ASSETS.fetch(request);
  },
};
