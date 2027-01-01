import { createFluxServer, getLanIpv4Addresses } from './app.mjs';

const port = Number(process.env.PORT || 3200);
const server = createFluxServer({ publicPort: port });

server.listen(port, '0.0.0.0', () => {
  const ips = getLanIpv4Addresses();
  console.log(`FluxWeb running at:`);
  console.log(`  Local: http://localhost:${port}`);
  for (const ip of ips) {
    console.log(`  LAN:   http://${ip}:${port}`);
  }
});

let shuttingDown = false;
function shutdown(signal) {
  if (shuttingDown) return;
  shuttingDown = true;
  console.log(`\nReceived ${signal}, shutting down gracefully...`);
  const forceTimer = setTimeout(() => {
    console.error('Forced shutdown after timeout');
    process.exit(1);
  }, 10_000);
  forceTimer.unref?.();
  server.close((err) => {
    clearTimeout(forceTimer);
    if (err) {
      console.error('Shutdown error:', err);
      process.exit(1);
    }
    process.exit(0);
  });
}

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('uncaughtException', (err) => {
  console.error('Uncaught exception:', err);
  shutdown('uncaughtException');
});
process.on('unhandledRejection', (reason) => {
  console.error('Unhandled rejection:', reason);
});