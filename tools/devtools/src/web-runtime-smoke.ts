import { spawn, type ChildProcessByStdio } from 'node:child_process';
import type { Readable } from 'node:stream';
import { existsSync } from 'node:fs';
import { chromium } from 'playwright-core';

const root = process.argv[2] ?? 'apps/studio_flutter/build/web';
const port = Number(process.argv[3] ?? 8877);
const chromeCandidates = [
  process.env.CHROME_PATH,
  '/usr/bin/google-chrome',
  '/usr/bin/chromium',
  '/opt/google/chrome/chrome',
  `${process.env.HOME}/.local/bin/google-chrome`,
].filter((value): value is string => Boolean(value));
const executablePath = chromeCandidates.find((path) => existsSync(path));

if (!executablePath) {
  console.error(`no Chrome/Chromium executable found; checked ${chromeCandidates.join(', ')}`);
  process.exit(2);
}

function wait(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function waitForServer(proc: ChildProcessByStdio<null, Readable, Readable>): Promise<void> {
  const deadline = Date.now() + 10_000;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/index.html`);
      if (response.ok) return;
    } catch {
      // server is still starting
    }
    if (proc.exitCode !== null) throw new Error(`web server exited early with ${proc.exitCode}`);
    await wait(100);
  }
  throw new Error('web server did not become ready');
}

const server = spawn('python3', ['tools/serve_web_coep.py', root, '--port', String(port)], {
  cwd: process.cwd(),
  stdio: ['ignore', 'pipe', 'pipe'],
});

try {
  await waitForServer(server);
  const browser = await chromium.launch({
    executablePath,
    headless: true,
    args: ['--no-sandbox', '--disable-dev-shm-usage'],
  });
  const page = await browser.newPage();
  const consoleErrors: string[] = [];
  page.on('console', (message) => {
    if (message.type() === 'error') consoleErrors.push(message.text());
  });
  page.on('pageerror', (error) => consoleErrors.push(error.message));
  await page.goto(`http://127.0.0.1:${port}/`, { waitUntil: 'domcontentloaded' });
  await page.waitForFunction(() => (globalThis as { crossOriginIsolated?: boolean }).crossOriginIsolated === true, undefined, { timeout: 10_000 });
  await page.getByText('Validated project id: demo-app', { exact: false }).waitFor({ timeout: 45_000 });
  const versionVisible = await page.getByText('Rust core version: 0.1.0', { exact: false }).isVisible();
  await browser.close();
  if (!versionVisible) {
    throw new Error('Rust core version proof was not visible');
  }
  const significantErrors = consoleErrors.filter((line) => !line.includes('favicon'));
  if (significantErrors.length > 0) {
    throw new Error(`browser console errors: ${significantErrors.join(' | ')}`);
  }
  console.log('web runtime smoke passed: cross-origin isolated page rendered real Rust validation proof');
} finally {
  server.kill('SIGTERM');
}
