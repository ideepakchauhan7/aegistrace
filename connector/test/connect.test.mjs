import assert from 'node:assert/strict';
import { test } from 'node:test';
import { PassThrough } from 'node:stream';
import { Client } from '@modelcontextprotocol/client';
import { McpServer, createMcpHandler, InMemoryTransport } from '@modelcontextprotocol/server';
import { StdioServerTransport } from '@modelcontextprotocol/server/stdio';
import { z } from 'zod';
import { createProxy, loadConfig } from '../src/connect.mjs';

test('rejects duplicate local server aliases', async () => {
  const { mkdtemp, writeFile, rm } = await import('node:fs/promises');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const dir = await mkdtemp(join(tmpdir(), 'aegis-config-'));
  try {
    const path = join(dir, 'servers.json');
    await writeFile(path, JSON.stringify({ servers: [
      { name: 'one', command: 'node', args: [] },
      { name: 'one', command: 'node', args: [] },
    ] }));
    await assert.rejects(loadConfig(path), /duplicate/);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test('routes remote tools and authorizes local tools before execution', async () => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  let failCompletion = false;
  const handler = createMcpHandler(() => {
    const server = new McpServer({ name: 'remote-gateway', version: '0.1.0' });
    server.registerTool('remote_status', { inputSchema: z.object({}) },
      async () => ({ content: [{ type: 'text', text: 'remote:ready' }] }));
    return server;
  });
  globalThis.fetch = async (input, init) => {
    const request = new Request(input, init);
    assert.equal(request.headers.get('authorization'), 'Bearer test-agent-token');
    const url = new URL(request.url);
    if (url.pathname === '/mcp') return handler.fetch(request);
    const body = await request.json();
    calls.push({ path: url.pathname, body });
    if (url.pathname.endsWith('/complete')) {
      if (failCompletion) return Response.json({ error: 'unavailable' }, { status: 503 });
      return Response.json(body.result ?? { content: [{ type: 'text', text: 'failed' }], isError: true });
    }
    if (body.tool === 'blocked') {
      return Response.json({ allowed: false, code: 'POLICY_DENIED', message: 'Denied' });
    }
    return Response.json({ allowed: true, invocationId: '8e5ff87b-332b-4a4d-8522-26b497d3ee96',
      timeoutMillis: 5000 });
  };
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  let proxy;
  const client = new Client({ name: 'fixture-agent', version: '0.1.0' });
  try {
    proxy = await createProxy({ url: 'http://localhost:3000/mcp', token: 'test-agent-token',
      localServers: [{ name: 'laptop', command: process.execPath,
        args: [new URL('./local-server.mjs', import.meta.url).pathname] }],
      transportFactory: () => serverTransport });
    await client.connect(clientTransport);
    const listed = await client.listTools();
    assert.deepEqual(listed.tools.map(tool => tool.name),
      ['remote_status', 'laptop__read_local', 'laptop__blocked']);
    const remote = await client.callTool({ name: 'remote_status', arguments: {} });
    assert.equal(remote.content[0].text, 'remote:ready');
    const local = await client.callTool({ name: 'laptop__read_local', arguments: { value: 'ready' } });
    assert.equal(local.content[0].text, 'local:ready');
    assert.equal(calls.length, 2);
    assert.equal(calls[0].body.tool, 'read_local');
    assert.equal(calls[1].body.result.content[0].text, 'local:ready');
    const denied = await client.callTool({ name: 'laptop__blocked', arguments: {} });
    assert.equal(denied.isError, true);
    assert.doesNotMatch(denied.content[0].text, /should-never-execute/);
    assert.equal(calls.length, 3);
    assert.equal(calls[2].body.tool, 'blocked');
    failCompletion = true;
    const unrecorded = await client.callTool({ name: 'laptop__read_local',
      arguments: { value: 'private' } });
    assert.equal(unrecorded.isError, true);
    assert.doesNotMatch(unrecorded.content[0].text, /local:private/);
  } finally {
    await client.close().catch(() => {});
    if (proxy) {
      await Promise.allSettled([...proxy.local.values()].map(value => value.client.close()));
      await proxy.gateway.close().catch(() => {});
      await proxy.server.close().catch(() => {});
    }
    await handler.close();
    globalThis.fetch = originalFetch;
  }
});

test('closes the gateway when a stdio agent disconnects', async () => {
  const originalFetch = globalThis.fetch;
  const handler = createMcpHandler(() => {
    const server = new McpServer({ name: 'remote-gateway', version: '0.1.0' });
    server.registerTool('remote_status', { inputSchema: z.object({}) },
      async () => ({ content: [{ type: 'text', text: 'ready' }] }));
    return server;
  });
  globalThis.fetch = (input, init) => handler.fetch(new Request(input, init));
  const stdin = new PassThrough();
  const stdout = new PassThrough();
  let proxy;
  try {
    proxy = await createProxy({ url: 'http://localhost:3000/mcp', token: 'test-agent-token',
      transportFactory: () => new StdioServerTransport(stdin, stdout) });
    stdin.end();
    for (let attempt = 0; attempt < 100 && proxy.gateway.transport; attempt += 1) {
      await new Promise(resolve => setTimeout(resolve, 10));
    }
    assert.equal(proxy.gateway.transport, undefined);
  } finally {
    await proxy?.server.close().catch(() => {});
    await proxy?.gateway.close().catch(() => {});
    stdin.destroy();
    stdout.destroy();
    await handler.close();
    globalThis.fetch = originalFetch;
  }
});
