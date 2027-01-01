import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { run } from '../src/cli.mjs';

test('local up creates private secrets and starts the Compose stack', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'aegis-local-'));
  const oldPath = process.env.PATH;
  const oldCapture = process.env.AEGISTRACE_TEST_DOCKER_ARGS;
  const secretKeys = ['POSTGRES_PASSWORD', 'AEGISTRACE_BOOTSTRAP_TOKEN', 'AEGISTRACE_REPLAY_INTERNAL_TOKEN'];
  const oldSecrets = Object.fromEntries(secretKeys.map(key => [key, process.env[key]]));
  try {
    for (const key of secretKeys) delete process.env[key];
    await writeFile(join(dir, 'compose.yaml'), 'services: {}\n');
    const fakeDocker = join(dir, 'docker');
    await writeFile(fakeDocker, '#!/bin/sh\nprintf "%s\\n" "$@" > "$AEGISTRACE_TEST_DOCKER_ARGS"\n',
      { mode: 0o755 });
    process.env.PATH = `${dir}:${oldPath}`;
    process.env.AEGISTRACE_TEST_DOCKER_ARGS = join(dir, 'docker-args');
    await run(['local', 'up', '--source', dir]);
    const envFile = await readFile(join(dir, '.env'), 'utf8');
    const secrets = Object.fromEntries(envFile.trim().split('\n').map(line => line.split('=')));
    assert.notEqual(secrets.AEGISTRACE_BOOTSTRAP_TOKEN, secrets.AEGISTRACE_REPLAY_INTERNAL_TOKEN);
    assert.ok(secrets.POSTGRES_PASSWORD.length >= 32);
    assert.equal((await stat(join(dir, '.env'))).mode & 0o777, 0o600);
    assert.match(await readFile(join(dir, 'docker-args'), 'utf8'), /compose\n-f\n.*compose.yaml\nup\n--build\n-d/);
    await run(['local', 'up', '--source', dir]);
    assert.equal(await readFile(join(dir, '.env'), 'utf8'), envFile);
  } finally {
    process.env.PATH = oldPath;
    for (const key of secretKeys) {
      if (oldSecrets[key] === undefined) delete process.env[key];
      else process.env[key] = oldSecrets[key];
    }
    if (oldCapture === undefined) delete process.env.AEGISTRACE_TEST_DOCKER_ARGS;
    else process.env.AEGISTRACE_TEST_DOCKER_ARGS = oldCapture;
    await rm(dir, { recursive: true, force: true });
  }
});
