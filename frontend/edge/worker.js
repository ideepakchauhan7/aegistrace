import { proxy } from './proxy.js';

export default {
  fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path.startsWith('/api/') || path === '/mcp') {
      return proxy(request, env);
    }
    return env.ASSETS.fetch(request);
  },
};
