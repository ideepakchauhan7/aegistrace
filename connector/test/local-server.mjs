import { McpServer } from '@modelcontextprotocol/server';
import { StdioServerTransport } from '@modelcontextprotocol/server/stdio';
import { z } from 'zod';

const server = new McpServer({ name: 'fixture-local', version: '0.1.0' });
server.registerTool('read_local', { inputSchema: z.object({ value: z.string() }) },
  async ({ value }) => ({ content: [{ type: 'text', text: `local:${value}` }] }));
server.registerTool('blocked', { inputSchema: z.object({}) },
  async () => ({ content: [{ type: 'text', text: 'should-never-execute' }] }));
await server.connect(new StdioServerTransport());
