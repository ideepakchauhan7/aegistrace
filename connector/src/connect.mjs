import { readFile } from 'node:fs/promises';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';
import { StdioClientTransport } from '@modelcontextprotocol/client/stdio';
import { Server } from '@modelcontextprotocol/server';
import { StdioServerTransport } from '@modelcontextprotocol/server/stdio';

const TOOL_SEPARATOR = '__';

function toolError(message) {
  return { content: [{ type: 'text', text: message }], isError: true };
}

async function allTools(client) {
  const tools = [];
  let cursor;
  for (let page = 0; page < 100; page += 1) {
    const result = await client.listTools(cursor ? { cursor } : undefined);
    tools.push(...result.tools);
    cursor = result.nextCursor;
    if (!cursor) return tools;
  }
  throw new Error('MCP tool listing exceeded 100 pages');
}

export function localToolName(server, tool) {
  return `${server}${TOOL_SEPARATOR}${tool}`;
}

export async function loadConfig(path) {
  if (!path) return [];
  const parsed = JSON.parse(await readFile(path, 'utf8'));
  if (!Array.isArray(parsed.servers)) throw new Error('Local MCP config needs a servers array');
  const seen = new Set();
  return parsed.servers.map(item => {
    if (!item || typeof item.name !== 'string'
        || !/^[a-z0-9][a-z0-9-]{0,39}$/.test(item.name)
        || item.name === 'default' || seen.has(item.name)
        || typeof item.command !== 'string' || !item.command
        || !Array.isArray(item.args) || item.args.some(arg => typeof arg !== 'string')
        || (item.env && (typeof item.env !== 'object' || Array.isArray(item.env)
            || Object.values(item.env).some(value => typeof value !== 'string')))
        || (item.envFrom && (!Array.isArray(item.envFrom)
            || item.envFrom.some(value => typeof value !== 'string')))) {
      throw new Error('Invalid or duplicate local MCP server configuration');
    }
    seen.add(item.name);
    return item;
  });
}

export async function postGateway(url, token, path, body) {
  const endpoint = new URL(path, url);
  const response = await fetch(endpoint, {
    method: 'POST',
    redirect: 'error',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(30000),
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(`Gateway returned HTTP ${response.status}`);
  return data;
}

export async function createProxy({ url, token, localServers = [],
                                    transportFactory = () => new StdioServerTransport() }) {
  if (!url || !token) throw new Error('AEGISTRACE_URL and AEGISTRACE_TOKEN are required');
  const endpoint = new URL(url);
  if (!['https:', 'http:'].includes(endpoint.protocol) || endpoint.pathname !== '/mcp'
      || (endpoint.protocol === 'http:' && !['localhost', '127.0.0.1', '[::1]'].includes(endpoint.hostname))) {
    throw new Error('Gateway URL must be HTTPS, or HTTP on localhost, and end in /mcp');
  }
  const gateway = new Client({ name: 'aegistrace-connector', version: '0.1.0' },
    { versionNegotiation: { mode: 'auto' } });
  const gatewayTransport = new StreamableHTTPClientTransport(endpoint, {
    requestInit: { headers: { Authorization: `Bearer ${token}` }, redirect: 'error' },
  });
  const local = new Map();
  try {
    await gateway.connect(gatewayTransport);
    const names = new Set();
    const remoteTools = await allTools(gateway);
    for (const tool of remoteTools) {
      if (names.has(tool.name)) throw new Error(`Duplicate tool name: ${tool.name}`);
      names.add(tool.name);
    }
    const offered = [...remoteTools];
    for (const item of localServers) {
      const client = new Client({ name: 'aegistrace-local-connector', version: '0.1.0' },
        { versionNegotiation: { mode: 'auto' } });
      const inherited = ['PATH', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA',
        'TMPDIR', 'TMP', 'TEMP', 'SystemRoot', 'LANG', ...(item.envFrom ?? [])];
      const childEnv = Object.fromEntries(inherited.filter(key => process.env[key])
        .map(key => [key, process.env[key]]));
      Object.assign(childEnv, item.env);
      delete childEnv.AEGISTRACE_TOKEN;
      delete childEnv.AEGISTRACE_BOOTSTRAP_TOKEN;
      delete childEnv.AEGISTRACE_REPLAY_INTERNAL_TOKEN;
      const child = new StdioClientTransport({ command: item.command, args: item.args,
        env: childEnv });
      await client.connect(child);
      local.set(item.name, { client, tools: new Map() });
      for (const tool of await allTools(client)) {
        const name = localToolName(item.name, tool.name);
        if (names.has(name)) throw new Error(`Duplicate tool name: ${name}`);
        names.add(name);
        local.get(item.name).tools.set(name, tool.name);
        offered.push({ ...tool, name });
      }
    }
    const server = new Server({ name: 'aegistrace', version: '0.1.0' },
      { capabilities: { tools: {} } });
    server.setRequestHandler('tools/list', async () => ({ tools: offered }));
    server.setRequestHandler('tools/call', async request => {
      const { name, arguments: args = {}, _meta: meta = {} } = request.params;
      const localEntry = [...local.entries()].find(([, value]) => value.tools.has(name));
      if (!localEntry) {
        if (!remoteTools.some(tool => tool.name === name)) return toolError('Unknown tool');
        try {
          return await gateway.callTool({ name, arguments: args, _meta: meta });
        } catch (error) {
          return toolError(`AegisTrace gateway call failed: ${error.message}`);
        }
      }
      const [serverName, target] = localEntry;
      const toolName = target.tools.get(name);
      let authorized;
      try {
        authorized = await postGateway(endpoint, token, '/api/v1/mcp/local/invocations', {
          server: serverName, tool: toolName, arguments: args,
          runId: meta?.['aegistrace/runId'], approvalId: meta?.['aegistrace/approvalId'],
        });
      } catch (error) {
        return toolError(`AegisTrace authorization unavailable: ${error.message}`);
      }
      if (!authorized.allowed) return toolError(`${authorized.code}: ${authorized.message}`);
      if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
        .test(authorized.invocationId ?? '') || !Number.isSafeInteger(authorized.timeoutMillis)
        || authorized.timeoutMillis < 1 || authorized.timeoutMillis > 3600000) {
        return toolError('AegisTrace returned an invalid authorization');
      }
      let result = null;
      try {
        result = await target.client.callTool({ name: toolName, arguments: args, _meta: meta },
          { timeout: authorized.timeoutMillis });
      } catch {
        // Completion records an uncertain outcome; raw local errors do not reach the agent.
      }
      try {
        return await postGateway(endpoint, token,
          `/api/v1/mcp/local/invocations/${authorized.invocationId}/complete`, { result });
      } catch (error) {
        return toolError(`AegisTrace outcome recording failed: ${error.message}`);
      }
    });
    const transport = transportFactory();
    if (transport instanceof StdioServerTransport) {
      server.onclose = () => {
        void Promise.allSettled([
          ...[...local.values()].map(value => value.client.close()),
          gateway.close(),
        ]);
      };
    }
    await server.connect(transport);
    return { server, gateway, local };
  } catch (error) {
    await Promise.allSettled([...local.values()].map(value => value.client.close()));
    await gateway.close().catch(() => {});
    throw error;
  }
}

export async function connect({ url, token, configPath }) {
  await createProxy({ url, token, localServers: await loadConfig(configPath) });
}
