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
