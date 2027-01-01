import { execFileSync } from 'node:child_process';
import { generateKeyPairSync, randomUUID, sign } from 'node:crypto';

// Use the running project's exact application image with disposable data and signing keys.
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8' }).trim();
const app = docker('compose', 'ps', '-q', 'app');
const image = docker('inspect', '-f', '{{.Config.Image}}', app);
export const project = 'tickets-smoke-' + randomUUID();
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwks = { keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'local', alg: 'RS256', use: 'sig' }] };
const issuer = 'http://keys:8000';
const override = `
services:
  postgres:
    ports: !reset []
    volumes: !override
      - type: tmpfs
        target: /var/lib/postgresql/data
  redis:
    ports: !reset []
  keys:
    image: node:24-alpine
    environment:
      JWKS: '${JSON.stringify(jwks)}'
    command:
      - node
      - -e
      - require('http').createServer((req,res)=>{res.setHeader('Content-Type','application/json');res.end(process.env.JWKS)}).listen(8000)
  app:
    image: "${image}"
    pull_policy: never
    ports: !override ["127.0.0.1::8080"]
    environment:
      JWT_ISSUER: "${issuer}"
      JWT_JWKS: "${issuer}/keys"
      JWT_AUDIENCE: ticket-booking
      MOCK_DECLINE: "false"
      HOLD_TTL: 10m
      EXPIRY_INTERVAL: 1s
      DB_POOL: 16
`;
export function compose(...args) {
  return execFileSync('docker', ['compose','-p',project,'-f','docker-compose.yml','-f','-',...args],
    { input: override, encoding: 'utf8', stdio: ['pipe','pipe','inherit'] }).trim();
}
const encode = data => Buffer.from(JSON.stringify(data)).toString('base64url');
export function credentials(sub) {
  const header = encode({ alg: 'RS256', kid: 'local' });
  const claims = encode({ sub, iss: issuer, aud: 'ticket-booking', exp: Math.floor(Date.now()/1000)+900 });
  const input = header + '.' + claims;
  return 'Bearer ' + input + '.' + sign('sha256',Buffer.from(input),privateKey).toString('base64url');
}