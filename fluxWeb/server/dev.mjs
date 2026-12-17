import { spawn } from 'node:child_process';
import { getLanIpv4Addresses } from './app.mjs';

const apiPort = Number(process.env.PORT || 3200);
const ips = getLanIpv4Addresses();
console.log(`[FluxWeb API] starting with --watch on http://0.0.0.0:${apiPort}`);
if (ips[0]) console.log(`[FluxWeb API] LAN QR target: http://${ips[0]}:${apiPort}`);

const api = spawn(process.execPath, ['--watch', 'server/index.mjs'], {
  stdio: 'inherit',
  env: { ...process.env, PORT: String(apiPort) },
});

const vite = spawn('npx', ['vite', 'client'], {
  stdio: 'inherit',
  shell: process.platform === 'win32',
});

function shutdown() {
  api.kill('SIGTERM');
  vite.kill('SIGTERM');
  process.exit(0);
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
vite.on('exit', (code) => {
  api.kill('SIGTERM');
  process.exit(code ?? 0);
});
