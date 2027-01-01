import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { Client } from '@modelcontextprotocol/client';
import { InMemoryTransport } from '@modelcontextprotocol/server';
import { createProxy } from '../src/connect.mjs';

const envFile = process.argv[2];
if (!envFile) throw new Error('Pass the isolated Compose env file path');
const settings = Object.fromEntries((await readFile(envFile, 'utf8')).trim().split('\n')
  .map(line => line.split(/=(.*)/s).slice(0, 2)));
const gateway = `http://127.0.0.1:${settings.GATEWAY_PORT}`;
const frontend = `http://localhost:${settings.FRONTEND_PORT}`;

async function api(path, token, body) {
  const response = await fetch(gateway + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
    redirect: 'error',
  });
  const data = await response.json().catch(() => ({}));
  assert.ok(response.ok, `${path} returned HTTP ${response.status}`);
  return data;
}

const slug = `e2e-${Date.now()}`;
const tenant = await api('/api/v1/tenants', settings.AEGISTRACE_BOOTSTRAP_TOKEN,
  { slug, name: 'MCP end to end', adminName: 'Admin' });
await api('/api/v1/mcp/servers', tenant.token,
  { name: 'extra', url: 'http://demo-mcp-server:8081/mcp' });
await api(`/api/v1/policies/workspaces/${tenant.workspaceId}/versions`, tenant.token, {
  sourceYaml: `schemaVersion: 1\nrules:\n  - id: allow-status\n    priority: 10\n    effect: ALLOW\n    tools: [read_status, extra__read_status, laptop__read_local]\n    roles: [DEVELOPER]\n`,
});
const member = await api('/api/v1/memberships', tenant.token, {
  workspaceId: tenant.workspaceId, name: 'agent', kind: 'AGENT', role: 'DEVELOPER',
});

const [agentTransport, connectorTransport] = InMemoryTransport.createLinkedPair();
let proxy;
const agent = new Client({ name: 'end-to-end-agent', version: '0.1.0' });
try {
  proxy = await createProxy({ url: `${frontend}/mcp`, token: member.token,
    localServers: [{ name: 'laptop', command: process.execPath,
      args: [new URL('./local-server.mjs', import.meta.url).pathname] }],
    transportFactory: () => connectorTransport });
  await agent.connect(agentTransport);
  const tools = (await agent.listTools()).tools.map(tool => tool.name);
  assert.ok(tools.includes('read_status'));
  assert.ok(tools.includes('extra__read_status'));
  assert.ok(tools.includes('laptop__read_local'));
  for (const name of ['read_status', 'extra__read_status']) {
    const result = await agent.callTool({ name, arguments: {} });
    assert.notEqual(result.isError, true, `${name} failed`);
  }
  const local = await agent.callTool({ name: 'laptop__read_local',
    arguments: { value: 'verified' } });
  assert.equal(local.content[0].text, 'local:verified');
  const events = await api('/api/v1/ledger/events', tenant.token);
  assert.equal(events.filter(event => event.payload.type === 'TOOL_OUTCOME').length, 3);
  process.stdout.write('Verified default HTTP, named HTTP, and local stdio tool calls with three ledger outcomes.\n');
} finally {
  await agent.close().catch(() => {});
  if (proxy) {
    await Promise.allSettled([...proxy.local.values()].map(value => value.client.close()));
    await proxy.gateway.close().catch(() => {});
    await proxy.server.close().catch(() => {});
  }
}
