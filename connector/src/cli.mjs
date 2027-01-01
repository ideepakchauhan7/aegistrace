import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { readFile, writeFile } from 'node:fs/promises';
import { randomBytes } from 'node:crypto';
import { resolve } from 'node:path';
import { connect } from './connect.mjs';

function option(args, name) {
  const index = args.indexOf(name);
  return index < 0 ? undefined : args[index + 1];
}

export async function run(args) {
  const command = args[0] ?? 'connect';
  if (command === 'connect') {
    await connect({
      url: option(args, '--url') ?? process.env.AEGISTRACE_URL,
      token: process.env.AEGISTRACE_TOKEN,
      configPath: option(args, '--config') ?? process.env.AEGISTRACE_LOCAL_MCP_CONFIG,
    });
    return;
  }
  if (command === 'local' && args[1] === 'up') {
    const source = resolve(option(args, '--source') ?? process.cwd());
    if (!existsSync(resolve(source, 'compose.yaml'))) {
      throw new Error('Local mode needs an AegisTrace source checkout; pass --source /path/to/AegisTrace');
    }
    const envFile = resolve(source, '.env');
    if (!existsSync(envFile)) {
      const secret = () => randomBytes(36).toString('base64url');
      const values = {
        POSTGRES_PASSWORD: process.env.POSTGRES_PASSWORD ?? secret(),
        AEGISTRACE_BOOTSTRAP_TOKEN: process.env.AEGISTRACE_BOOTSTRAP_TOKEN ?? secret(),
        AEGISTRACE_REPLAY_INTERNAL_TOKEN: process.env.AEGISTRACE_REPLAY_INTERNAL_TOKEN ?? secret(),
      };
      await writeFile(envFile, Object.entries(values).map(([key, value]) => `${key}=${value}`).join('\n') + '\n',
        { flag: 'wx', mode: 0o600 });
      process.stderr.write('Generated local secrets in the source checkout .env (mode 0600).\n');
    }
    const child = spawn('docker', ['compose', '-f', resolve(source, 'compose.yaml'), 'up', '--build', '-d'],
      { cwd: source, env: process.env, stdio: 'inherit' });
    const code = await new Promise((done, reject) => {
      child.on('error', reject);
      child.on('exit', done);
    });
    if (code !== 0) throw new Error(`Docker Compose exited with status ${code}`);
    const contents = await readFile(envFile, 'utf8');
    const configuredPort = contents.match(/^FRONTEND_PORT=(\d+)$/m)?.[1];
    const port = process.env.FRONTEND_PORT ?? configuredPort ?? '3000';
    process.stderr.write(`AegisTrace local stack started. MCP URL: http://localhost:${port}/mcp\n`);
    return;
  }
  throw new Error('Use "connect [--url URL] [--config FILE]" or "local up --source PATH"');
}
