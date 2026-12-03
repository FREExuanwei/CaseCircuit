import { spawn, spawnSync } from 'node:child_process'
import { randomBytes, randomUUID } from 'node:crypto'
import { createReadStream, existsSync, readFileSync, realpathSync, openSync, closeSync, writeFileSync, unlinkSync, renameSync, mkdirSync, statSync } from 'node:fs'
import { createServer, request as tlsRequest } from 'node:https'
import { request as apiRequest } from 'node:http'
import { createServer as reservePort } from 'node:net'
import { dirname, join, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout as delay } from 'node:timers/promises'

const entry = fileURLToPath(import.meta.url)
const home = realpathSync(resolve(dirname(entry), '../..'))
const loopback = '127.0.0.1'
const [command, ...options] = process.argv.slice(2)
const args = new Map()
for (let index = 0; index < options.length; index += 2) {
  const name = options[index]
  if (!['--mode', '--port', '--api-port', '--instance', '--launch-id'].includes(name) || !options[index + 1] || args.has(name)) {
    throw new Error('Unknown or incomplete deployment option.')
  }
  args.set(name, options[index + 1])
}
const instance = args.get('--instance') ?? 'default'
if (!/^[a-zA-Z0-9_-]{1,32}$/.test(instance)) throw new Error('Use 1–32 letters, digits, underscores or hyphens for the instance.')
const directory = join(home, '.runtime', 'windows-native', instance)
mkdirSync(directory, { recursive: true })
if (realpathSync(directory).toLowerCase() !== directory.toLowerCase()) throw new Error('The runtime directory cannot redirect to another path.')
const statePath = join(directory, 'state.json')
const stopPath = join(directory, 'stop.request')
const launcherLog = join(directory, 'launcher.log')
const backendLog = join(directory, 'backend.log')
const childEnvironment = Object.fromEntries(['SystemRoot', 'WINDIR', 'SystemDrive', 'PATH', 'TEMP', 'TMP', 'USERPROFILE']
  .filter(name => process.env[name]).map(name => [name, process.env[name]]))
const healthPath = '/api/v1/health'
const downloadTypes = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.ico': 'image/x-icon', '.webp': 'image/webp', '.woff2': 'font/woff2',
}

function port(name, fallback) {
  const value = Number(args.get(name) ?? fallback)
  if (!Number.isInteger(value) || value < 1024 || value > 65535) throw new Error('Choose a port between 1024 and 65535.')
  return value
}

function readState() {
  if (!existsSync(statePath)) return null
  return JSON.parse(readFileSync(statePath, 'utf8'))
}

function saveState(value) {
  const temporary = statePath + '.new'
  writeFileSync(temporary, JSON.stringify(value) + '\n')
  renameSync(temporary, statePath)
}

function identify(pid) {
  if (!Number.isSafeInteger(pid) || pid < 1) return null
  const script = '[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; '
    + '$processMatch=Get-Process -Id ' + pid + ' -ErrorAction SilentlyContinue; '
    + 'if($processMatch){[pscustomobject]@{pid=$processMatch.Id;path=$processMatch.Path; '
    + 'started=$processMatch.StartTime.ToUniversalTime().ToString("o")}|ConvertTo-Json -Compress}; exit 0'
  const result = spawnSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', script],
    { encoding: 'utf8', windowsHide: true, timeout: 8_000, env: childEnvironment })
  if (result.error || result.status !== 0) throw new Error('Could not verify the Windows process identity.')
  const record = result.stdout.trim()
  return record ? JSON.parse(record) : null
}

function matches(actual, expected) {
  return Boolean(actual?.path && expected?.path && actual.pid === expected.pid && actual.started === expected.started
    && actual.path.toLowerCase() === expected.path.toLowerCase())
}

function authConfig(mode) {
  if (mode === 'health') return {}
  const required = ['CASECIRCUIT_DB_URL', 'CASECIRCUIT_DB_USER', 'CASECIRCUIT_DB_PASSWORD']
  if (required.some(name => !process.env[name])) throw new Error('Inject the dedicated MySQL runtime configuration into this process first.')
  const jdbc = process.env.CASECIRCUIT_DB_URL
  let url
  try { url = new URL(jdbc.slice(5)) } catch { throw new Error('Configure a dedicated CaseCircuit MySQL JDBC URL.') }
  if (!jdbc.startsWith('jdbc:mysql://') || !['/casecircuit_dev', '/casecircuit_test', '/casecircuit_app'].includes(url.pathname)
    || url.username || url.password || [...url.searchParams.keys()].some(key => /user|password|token|secret/i.test(key))
    || !['REQUIRED', 'VERIFY_CA', 'VERIFY_IDENTITY'].includes(url.searchParams.get('sslMode'))) {
    throw new Error('Use a dedicated schema and an explicit TLS sslMode. Supply credentials separately.')
  }
  return Object.fromEntries(required.map(key => [key, process.env[key]]))
}

function resolveJava() {
  const found = spawnSync('where.exe', ['java.exe'], { encoding: 'utf8', env: childEnvironment, windowsHide: true })
  if (found.status !== 0 || !found.stdout.trim()) throw new Error('Java 25 and its companion keytool must already be available.')
  return realpathSync(found.stdout.trim().split(/\r?\n/)[0])
}

function certificate(java, launchId) {
  const keytool = join(dirname(java), 'keytool.exe')
  const pfx = join(directory, 'tls-' + launchId + '.p12')
  const pem = join(directory, 'ca-' + launchId + '.pem')
  const passphrase = randomBytes(32).toString('hex')
  const env = { ...childEnvironment, CASECIRCUIT_EPHEMERAL_CERT_PASSWORD: passphrase }
  const shared = ['-storetype', 'PKCS12', '-keystore', pfx, '-storepass:env', 'CASECIRCUIT_EPHEMERAL_CERT_PASSWORD']
  function call(value) {
    const result = spawnSync(keytool, [...value, ...shared], { windowsHide: true, env, stdio: 'ignore' })
    if (result.error || result.status !== 0) throw new Error('The installed keytool could not create the loopback certificate.')
  }
  try {
    call(['-genkeypair', '-alias', 'casecircuit-loopback', '-keyalg', 'RSA', '-keysize', '2048',
      '-validity', '2', '-dname', 'CN=CaseCircuit Loopback', '-ext', 'SAN=IP:127.0.0.1',
      '-ext', 'EKU=serverAuth', '-noprompt'])
    call(['-exportcert', '-alias', 'casecircuit-loopback', '-rfc', '-file', pem])
    return { pfx: readFileSync(pfx), passphrase, pem }
  } finally {
    if (existsSync(pfx)) unlinkSync(pfx)
  }
}

function proxy(request, response, apiPort) {
  const drop = new Set(['connection', 'host', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
    'te', 'trailer', 'transfer-encoding', 'upgrade', 'forwarded', 'x-real-ip',
    ...String(request.headers.connection ?? '').toLowerCase().split(',').map(token => token.trim())])
  const headers = Object.fromEntries(Object.entries(request.headers)
    .filter(([name]) => !drop.has(name) && !name.startsWith('x-forwarded-')))
  headers['x-forwarded-for'] = loopback
  headers['x-forwarded-proto'] = 'https'
  headers['x-forwarded-host'] = request.headers.host
  const upstream = apiRequest({ hostname: loopback, port: apiPort, path: request.url, method: request.method, headers }, reply => {
    const upstreamHeaders = Object.fromEntries(Object.entries(reply.headers)
      .filter(([name]) => !['connection', 'transfer-encoding', 'keep-alive', 'upgrade'].includes(name)))
    response.writeHead(reply.statusCode ?? 502, upstreamHeaders)
    reply.on('error', () => response.destroy())
    reply.pipe(response)
  })
  response.on('close', () => upstream.destroy())
  upstream.on('error', () => {
    if (!response.headersSent) response.writeHead(502, { 'Content-Type': 'text/plain; charset=utf-8' }).end('CaseCircuit API is unavailable.')
    else response.destroy()
  })
  request.on('error', () => upstream.destroy())
  request.pipe(upstream)
}

function frontend(tls, web, frontendPort, apiPort, launchId) {
  const host = loopback + ':' + frontendPort
  const server = createServer({ pfx: tls.pfx, passphrase: tls.passphrase, minVersion: 'TLSv1.2' }, (request, response) => {
    response.setHeader('X-CaseCircuit-Instance', launchId)
    response.setHeader('X-Content-Type-Options', 'nosniff')
    response.setHeader('Referrer-Policy', 'no-referrer')
    if (request.headers.host !== host || !request.url?.startsWith('/') || request.url.startsWith('//')
      || /\\|%(?:2f|5c)/i.test(request.url.split('?')[0])) {
      response.writeHead(400).end()
      return
    }
    const path = new URL(request.url, 'https://' + host).pathname
    if (path === '/api/v1' || path.startsWith('/api/v1/')) {
      proxy(request, response, apiPort)
      return
    }
    if (!['GET', 'HEAD'].includes(request.method)) { response.writeHead(405).end(); return }
    if (!/^\/(?:assets\/[a-zA-Z0-9._-]+|favicon\.ico|vite\.svg)?$/.test(path)
      && !/^\/(?:t\/[^/]+(?:\/.*)?|platform\/.*|account|health|organizations|join|workbench|login|register)\/?$/.test(path)) {
      response.writeHead(404).end()
      return
    }
    const asset = path.startsWith('/assets/') || path === '/favicon.ico' || path === '/vite.svg'
    const name = asset ? join(web, path.slice(1)) : join(web, 'index.html')
    try {
      const real = realpathSync(name)
      if (!real.startsWith(web + sep)) { response.writeHead(404).end(); return }
      const kind = downloadTypes[real.slice(real.lastIndexOf('.'))]
      if (!kind || !statSync(real).isFile()) { response.writeHead(404).end(); return }
      response.writeHead(200, {
        'Content-Type': kind,
        'Content-Length': statSync(real).size,
        'Cache-Control': asset && /-[a-zA-Z0-9_-]{8,}\.[^.]+$/.test(path) ? 'public, max-age=31536000, immutable' : 'no-cache',
        'Content-Security-Policy': "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
      })
      if (request.method === 'HEAD') response.end()
      else createReadStream(real).on('error', () => response.destroy()).pipe(response)
    } catch { response.writeHead(404).end() }
  })
  server.headersTimeout = 15_000
  server.requestTimeout = 120_000
  return server
}

async function health(state) {
  try {
    return await new Promise((accept, reject) => {
      const request = tlsRequest(state.origin + healthPath, { ca: readFileSync(state.certificate), timeout: 1_500 }, response => {
        let data = ''
        response.on('data', buffer => {
          data += buffer
          if (data.length > 10_000) request.destroy()
        })
        response.on('error', reject)
        response.on('end', () => {
          if (response.headers['x-casecircuit-instance'] !== state.launchId) { accept('unknown'); return }
          try {
            const reported = JSON.parse(data)
            accept(response.statusCode === 200 && reported.data?.service === 'casecircuit-api' && reported.data?.status === 'UP' ? 'UP' : 'DOWN')
          } catch { accept('DOWN') }
        })
      })
      request.on('timeout', () => request.destroy())
      request.on('error', reject)
      request.end()
    })
  } catch { return 'unknown' }
}

async function run(mode, frontendPort, apiPort, launchId) {
  if (args.get('--launch-id') !== launchId || !/^[a-f0-9-]{36}$/.test(launchId)) throw new Error('Invalid local launch.')
  const java = resolveJava()
  const tls = certificate(java, launchId)
  const web = realpathSync(join(home, 'frontend', 'dist'))
  const jar = realpathSync(join(home, 'backend', 'target', 'casecircuit-api-0.2.0.jar'))
  const origin = 'https://' + loopback + ':' + frontendPort
  const env = { ...childEnvironment, ...authConfig(mode), CASECIRCUIT_ORIGIN: origin,
    CASECIRCUIT_ATTACHMENTS_ENABLED: 'false', CASECIRCUIT_REGISTRATION_ENABLED: 'false' }
  const reservation = reservePort()
  await new Promise((accept, reject) => reservation.listen(apiPort, loopback, accept).once('error', reject))
  await new Promise((accept, reject) => reservation.close(error => error ? reject(error) : accept()))
  const server = frontend(tls, web, frontendPort, apiPort, launchId)
  await new Promise((accept, reject) => server.listen(frontendPort, loopback, accept).once('error', reject))
  const log = openSync(backendLog, 'a')
  const javaArgs = ['-jar', jar, '--server.address=' + loopback, '--server.port=' + apiPort,
    '--spring.liquibase.enabled=false', '--springdoc.api-docs.enabled=false', '--springdoc.swagger-ui.enabled=false',
    '--casecircuit.attachments.enabled=false', '--casecircuit.registration-enabled=false']
  if (mode === 'mysql') javaArgs.push('--spring.profiles.active=mysql')
  const child = spawn(java, javaArgs, { cwd: home, env, windowsHide: true, stdio: ['ignore', log, log] })
  closeSync(log)
  let childFailed = false
  child.once('error', () => { childFailed = true })
  let state
  let stopped = false
  try {
    const supervisor = identify(process.pid)
    const backend = identify(child.pid)
    if (!supervisor?.path || !backend?.path) throw new Error('Could not verify the supervisor and API process.')
    state = { status: 'starting', launchId, mode, origin, certificate: tls.pem, backendLog, launcherLog, supervisor, backend }
    saveState(state)
    const deadline = Date.now() + 60_000
    while (Date.now() < deadline && !childFailed && child.exitCode === null && await health(state) !== 'UP') await delay(300)
    if (await health(state) !== 'UP' || childFailed || child.exitCode !== null) throw new Error('Packaged API did not become healthy.')
    saveState({ ...state, status: 'running' })
    while (child.exitCode === null) {
      if (existsSync(stopPath) && readFileSync(stopPath, 'utf8').trim() === launchId) { stopped = true; break }
      await delay(300)
    }
  } finally {
    server.close()
    server.closeAllConnections()
    // The supervisor closes only the process handle it received from spawn.
    if (child.exitCode === null && child.signalCode === null) child.kill()
    for (let count = 0; child.exitCode === null && child.signalCode === null && count < 25; count++) await delay(200)
    if (existsSync(stopPath)) unlinkSync(stopPath)
    if (state) saveState({ ...state, status: stopped ? 'stopped' : 'failed' })
  }
}

async function start() {
  const mode = args.get('--mode') ?? 'health'
  const frontendPort = port('--port', 8443)
  const apiPort = port('--api-port', 18080)
  if (!['health', 'mysql'].includes(mode) || frontendPort === apiPort) throw new Error('Choose health or mysql and distinct ports.')
  const config = authConfig(mode)
  const lock = join(directory, 'start.lock')
  const held = openSync(lock, 'wx')
  try {
    const previous = readState()
    if (matches(identify(previous?.supervisor?.pid), previous?.supervisor)
      || matches(identify(previous?.backend?.pid), previous?.backend)) {
      throw new Error('The recorded CaseCircuit process is still running. Check status first.')
    }
    if (!existsSync(join(home, 'frontend', 'dist', 'index.html'))
      || !existsSync(join(home, 'backend', 'target', 'casecircuit-api-0.2.0.jar'))) throw new Error('Build or install the JAR and frontend dist first.')
    const launchId = randomUUID()
    const log = openSync(launcherLog, 'a')
    const child = spawn(process.execPath, [entry, '_serve', '--mode', mode, '--port', String(frontendPort),
      '--api-port', String(apiPort), '--instance', instance, '--launch-id', launchId],
    { env: { ...childEnvironment, ...config }, cwd: home, stdio: ['ignore', log, log], detached: true, windowsHide: true })
    closeSync(log)
    let failed = false
    child.once('error', () => { failed = true })
    child.unref()
    for (let count = 0; count < 240 && !failed && child.exitCode === null; count++) {
      const current = readState()
      if (current?.launchId === launchId && current.status === 'running') { await status(); return }
      if (current?.launchId === launchId && current.status === 'failed') break
      await delay(300)
    }
    throw new Error('Deployment did not start. Check the project runtime launcher and backend logs.')
  } finally {
    closeSync(held)
    unlinkSync(lock)
  }
}

async function status() {
  const state = readState()
  if (!state) { console.log(JSON.stringify({ status: 'stopped' })); return }
  const processVerified = matches(identify(state.supervisor?.pid), state.supervisor)
  const backendVerified = matches(identify(state.backend?.pid), state.backend)
  const readiness = processVerified ? await health(state) : 'unknown'
  console.log(JSON.stringify({ ...state, processVerified, backendVerified, health: readiness,
    status: state.status === 'stopped' ? 'stopped' : processVerified && backendVerified && readiness === 'UP' ? 'running' : 'unavailable' }))
}

async function stop() {
  const state = readState()
  if (!state || state.status === 'stopped') { await status(); return }
  if (!matches(identify(state.supervisor?.pid), state.supervisor)
    || !matches(identify(state.backend?.pid), state.backend) || await health(state) === 'unknown') {
    throw new Error('Process identity does not match the launch record. No process was stopped.')
  }
  writeFileSync(stopPath, state.launchId + '\n')
  for (let count = 0; count < 45; count++) {
    if (readState()?.status === 'stopped') { await status(); return }
    await delay(300)
  }
  throw new Error('The verified supervisor did not confirm shutdown.')
}

try {
  if (process.platform !== 'win32') throw new Error('Use the Windows launcher on Windows.')
  if (command === 'start') await start()
  else if (command === 'status') await status()
  else if (command === 'stop') await stop()
  else if (command === '_serve') await run(args.get('--mode'), port('--port', 8443), port('--api-port', 18080), args.get('--launch-id'))
  else throw new Error('Use start, status, or stop.')
} catch (error) {
  console.error(error.message)
  process.exitCode = 1
}
