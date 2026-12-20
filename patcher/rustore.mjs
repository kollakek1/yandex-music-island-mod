// rustore.mjs — minimal RuStore client (no external dependencies, Node 18+).
//
// Flow (verified against RuStore's public web/Android API, 2026-12):
//   1. POST https://api.rustore.ru/v1/secure/nonce            -> { nonce }
//   2. X-Client-Signature = base64(HMAC-SHA256(KEY, base64decode(nonce) || CERT))
//   3. GET  https://backapi.rustore.ru/applicationData/overallInfo/<package>  (signed headers)
//   4. POST https://backapi.rustore.ru/v3/showcase/apps/download-link
//           body {"appId":<id>,"firstInstall":true}            (signed headers)
//           -> { versionCode, versionId, downloadUrls:[{url,size,hash}] }
//   5. RuStore currently returns a single universal APK as a ".zip" download URL; the ".apk"
//      twin URL (same basename, ".zip" -> ".apk") is the raw universal APK and has a different
//      size than the ".zip" entry.
//
// TLS: secure by default. static-m.rustore.ru chains to Russian Trusted Root CA, so set
// NODE_EXTRA_CA_CERTS=vendor/certs/russian_trusted_root_ca.pem (workflow does this automatically).
// For local diagnostics only, { insecureTls: true } / RUSTORE_TLS_INSECURE=1 is still supported.

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import https from 'node:https';
import { URL } from 'node:url';

export const RUSTORE_API = {
  nonceUrl: 'https://api.rustore.ru/v1/secure/nonce',
  overallInfoUrl: (pkg) => `https://backapi.rustore.ru/applicationData/overallInfo/${encodeURIComponent(pkg)}`,
  downloadLinkUrl: 'https://backapi.rustore.ru/v3/showcase/apps/download-link',
  key: Buffer.from('K+eeiCbnVFnZ71KEVal0g5siHaX6v6drh8upeLgEPoU=', 'base64'),
  cert: Buffer.from('Zh8ggo73gN4LebxZ8mowhkMWNV8w5Pkc+hSiB5GDmRQ=', 'base64'),
  userAgent: 'RuStore/1.105.0.2 (Android 16; SDK 36; arm64-v8a; Google Pixel 8 Pro; ru)',
};

export function insecureTlsFromEnv(env = process.env) {
  const v = String(env.RUSTORE_TLS_INSECURE ?? '').toLowerCase();
  return v === '1' || v === 'true' || v === 'yes' || String(env.NODE_TLS_REJECT_UNAUTHORIZED ?? '') === '0';
}

/**
 * Device id in Obtainium's format: "<16 hex chars>-<suffix>", suffix derived from the
 * Pixel 8 Pro ("husky") device profile.
 */
export function randomDeviceId() {
  const rand = crypto.randomBytes(8).toString('hex');
  const hash = (s) => {
    let h = 0;
    for (const ch of s) h = (Math.imul(31, h) + ch.charCodeAt(0)) | 0;
    return h;
  };
  const m = hash('Google');
  const mo = hash('Pixel 8 Pro');
  const h = hash('husky');
  const d = hash('husky');
  const suffix = (d + Math.imul((h + Math.imul((mo + Math.imul(m, 31)), 31)), 31)) | 0;
  return `${rand}-${suffix}`;
}

export function buildBaseHeaders(deviceId) {
  return {
    deviceId,
    firmwareVer: '16',
    androidSdkVer: '36',
    deviceManufacturerName: 'Google',
    deviceModelName: 'Pixel 8 Pro',
    deviceModel: 'Google Pixel 8 Pro',
    firmwareLang: 'ru',
    ruStoreVerCode: '1105002',
    deviceType: 'mobile',
    'User-Agent': RUSTORE_API.userAgent,
  };
}

export function signNonce(nonceBase64) {
  return crypto
    .createHmac('sha256', RUSTORE_API.key)
    .update(Buffer.concat([Buffer.from(nonceBase64, 'base64'), RUSTORE_API.cert]))
    .digest('base64');
}

// ---------------------------------------------------------------- HTTP helper

/**
 * Low-level HTTP(S) request using node:http/https. Supports redirects for GET/HEAD and
 * per-request insecure TLS (never global). Resolves { status, headers, body: Buffer, url }.
 */
export function httpRequest(url, opts = {}) {
  const {
    method = 'GET',
    headers = {},
    body = null,
    insecureTls = false,
    timeoutMs = 30000,
    maxRedirects = 5,
  } = opts;
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { reject(new Error(`Invalid URL: ${url}`)); return; }
    const mod = u.protocol === 'http:' ? http : https;
    const reqHeaders = { ...headers };
    if (body != null && !Object.keys(reqHeaders).some((k) => k.toLowerCase() === 'content-length')) {
      reqHeaders['Content-Length'] = Buffer.byteLength(body);
    }
    const req = mod.request(
      {
        protocol: u.protocol,
        hostname: u.hostname,
        port: u.port || undefined,
        path: u.pathname + u.search,
        method,
        headers: reqHeaders,
        rejectUnauthorized: !insecureTls,
        servername: u.hostname,
      },
      (res) => {
        const status = res.statusCode || 0;
        const loc = res.headers.location;
        if (status >= 300 && status < 400 && loc && (method === 'GET' || method === 'HEAD') && maxRedirects > 0) {
          res.resume();
          const next = new URL(loc, url).toString();
          resolve(httpRequest(next, { method, headers, body: null, insecureTls, timeoutMs, maxRedirects: maxRedirects - 1 }));
          return;
        }
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => resolve({ status, headers: res.headers, body: Buffer.concat(chunks), url }));
        res.on('error', reject);
      }
    );
    req.setTimeout(timeoutMs, () => req.destroy(new Error(`Request timed out after ${timeoutMs} ms: ${method} ${url}`)));
    req.on('error', (err) => {
      const hint = !insecureTls && /certificate|self.signed|unable to (get|verify)/i.test(String(err && err.message))
        ? ' (TLS trust problem for RuStore CDN? set NODE_EXTRA_CA_CERTS=vendor/certs/russian_trusted_root_ca.pem; keep TLS verification on in CI)'
        : '';
      reject(new Error(`${method} ${url} failed: ${err && err.message ? err.message : err}${hint}`));
    });
    if (body != null) req.write(body);
    req.end();
  });
}

function parseJson(res, what) {
  const text = res.body.toString('utf8');
  if (res.status < 200 || res.status >= 300) {
    throw new Error(`${what} failed: HTTP ${res.status}: ${text.slice(0, 300)}`);
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`${what} returned non-JSON (HTTP ${res.status}): ${text.slice(0, 200)}`);
  }
}

// ---------------------------------------------------------------- API calls

/** Request a fresh nonce and return { deviceId, nonce, signature, headers }. */
export async function createSignedHeaders(opts = {}) {
  const { insecureTls = false, deviceId = randomDeviceId(), timeoutMs = 30000 } = opts;
  const base = buildBaseHeaders(deviceId);
  const nonceRes = await httpRequest(RUSTORE_API.nonceUrl, { method: 'POST', headers: base, insecureTls, timeoutMs });
  const nonceJson = parseJson(nonceRes, 'RuStore nonce request');
  const nonce = nonceJson && (nonceJson.nonce ?? (nonceJson.body && nonceJson.body.nonce));
  if (!nonce || typeof nonce !== 'string') throw new Error('RuStore nonce response has no "nonce" field');
  const signature = signNonce(nonce);
  return {
    deviceId,
    nonce,
    signature,
    headers: { ...base, 'X-Client-Signature': signature, Accept: 'application/json' },
  };
}

/** GET overallInfo for a package. Returns the parsed JSON (RuStore wraps payload in .body). */
export async function getOverallInfo(packageName, opts = {}) {
  const session = await createSignedHeaders(opts);
  const res = await httpRequest(RUSTORE_API.overallInfoUrl(packageName), {
    method: 'GET',
    headers: session.headers,
    insecureTls: opts.insecureTls ?? false,
    timeoutMs: opts.timeoutMs ?? 30000,
  });
  return parseJson(res, `RuStore overallInfo(${packageName})`);
}

/** POST download-link for an appId. Returns the parsed JSON. */
export async function getDownloadLink(appId, opts = {}) {
  const session = await createSignedHeaders(opts);
  const payload = JSON.stringify({ appId: Number(appId), firstInstall: true });
  const res = await httpRequest(RUSTORE_API.downloadLinkUrl, {
    method: 'POST',
    headers: { ...session.headers, 'Content-Type': 'application/json' },
    body: Buffer.from(payload, 'utf8'),
    insecureTls: opts.insecureTls ?? false,
    timeoutMs: opts.timeoutMs ?? 30000,
  });
  return parseJson(res, `RuStore download-link(${appId})`);
}

/** HEAD a URL and return its Content-Length (number) or null. */
export async function headContentLength(url, opts = {}) {
  try {
    const res = await httpRequest(url, {
      method: 'HEAD',
      headers: opts.headers || {},
      insecureTls: opts.insecureTls ?? false,
      timeoutMs: opts.timeoutMs ?? 30000,
      maxRedirects: 8,
    });
    if (res.status >= 200 && res.status < 300) {
      const cl = Number(res.headers['content-length']);
      if (Number.isFinite(cl) && cl > 0) return cl;
    }
  } catch { /* best-effort */ }
  return null;
}

/**
 * Interpret downloadUrls from download-link.
 * Returns one of:
 *   { kind: 'apk', url, listedUrl, listedSize, listedHash }
 *   { kind: 'apk-from-zip', url, listedUrl, listedSize, listedHash }
 *   { kind: 'split', urls: [...] }   (multiple split APKs — not supported by the universal pipeline)
 */
export function resolveDownloadTarget(downloadUrls) {
  const urls = Array.isArray(downloadUrls) ? downloadUrls.filter((u) => u && u.url) : [];
  if (urls.length === 0) throw new Error('RuStore download-link returned no downloadUrls');
  if (urls.length > 1) {
    return {
      kind: 'split',
      urls: urls.map((u) => ({ url: u.url, size: u.size ?? null, hash: u.hash ?? null })),
    };
  }
  const u = urls[0];
  const listedUrl = u.url;
  const listedSize = u.size != null ? Number(u.size) : null;
  const listedHash = u.hash ?? null;
  if (/\.zip(?:\?.*)?$/i.test(listedUrl)) {
    return {
      kind: 'apk-from-zip',
      url: listedUrl.replace(/\.zip(?=(?:\?.*)?$)/i, '.apk'),
      listedUrl,
      listedSize,
      listedHash,
    };
  }
  if (/\.apk(?:\?.*)?$/i.test(listedUrl)) {
    return { kind: 'apk', url: listedUrl, listedUrl, listedSize, listedHash };
  }
  // Unknown extension: still return the listed URL (caller decides).
  return { kind: 'unknown', url: listedUrl, listedUrl, listedSize, listedHash };
}

// ---------------------------------------------------------------- download

function openGetStream(url, { headers = {}, insecureTls = false, timeoutMs = 120000, maxRedirects = 10 } = {}) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch { reject(new Error(`Invalid URL: ${url}`)); return; }
    const mod = u.protocol === 'http:' ? http : https;
    const req = mod.get(
      {
        protocol: u.protocol,
        hostname: u.hostname,
        port: u.port || undefined,
        path: u.pathname + u.search,
        headers: { 'User-Agent': RUSTORE_API.userAgent, ...headers },
        rejectUnauthorized: !insecureTls,
        servername: u.hostname,
      },
      (res) => {
        const status = res.statusCode || 0;
        if (status >= 300 && status < 400 && res.headers.location) {
          res.resume();
          if (maxRedirects <= 0) { reject(new Error(`Too many redirects downloading ${url}`)); return; }
          const next = new URL(res.headers.location, url).toString();
          openGetStream(next, { headers, insecureTls, timeoutMs, maxRedirects: maxRedirects - 1 }).then(resolve, reject);
          return;
        }
        if (status !== 200) {
          const chunks = [];
          res.on('data', (c) => chunks.push(c));
          res.on('end', () => reject(new Error(`Download failed: HTTP ${status} for ${url}: ${Buffer.concat(chunks).toString('utf8').slice(0, 200)}`)));
          return;
        }
        resolve({ res, url });
      }
    );
    req.setTimeout(timeoutMs, () => req.destroy(new Error(`Download timed out after ${timeoutMs} ms: ${url}`)));
    req.on('error', (err) => {
      const hint = !insecureTls && /certificate|self.signed|unable to (get|verify)/i.test(String(err && err.message))
        ? ' (TLS trust problem for RuStore CDN? set NODE_EXTRA_CA_CERTS=vendor/certs/russian_trusted_root_ca.pem; keep TLS verification on in CI)'
        : '';
      reject(new Error(`Download error for ${url}: ${err && err.message ? err.message : err}${hint}`));
    });
  });
}

/**
 * Stream-download a URL to destPath (via destPath + '.part', atomic rename).
 * Returns { path, bytes, sha256, contentType }.
 */
export async function downloadFile(url, destPath, opts = {}) {
  const { insecureTls = false, onProgress = null, timeoutMs = 180000, headers = {} } = opts;
  const absDest = path.resolve(destPath);
  fs.mkdirSync(path.dirname(absDest), { recursive: true });
  const tmp = `${absDest}.part`;
  const { res } = await openGetStream(url, { headers, insecureTls, timeoutMs });
  const totalHeader = Number(res.headers['content-length']);
  const total = Number.isFinite(totalHeader) && totalHeader > 0 ? totalHeader : null;
  const hash = crypto.createHash('sha256');
  let bytes = 0;
  let lastReport = Date.now();
  try {
    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(tmp);
      let failed = false;
      const fail = (err) => { if (!failed) { failed = true; out.destroy(); res.destroy(); reject(err); } };
      res.on('data', (chunk) => {
        bytes += chunk.length;
        hash.update(chunk);
        if (onProgress && Date.now() - lastReport > 2000) {
          lastReport = Date.now();
          try { onProgress(bytes, total); } catch { /* ignore */ }
        }
      });
      res.on('error', fail);
      out.on('error', fail);
      res.on('aborted', () => fail(new Error('download aborted')));
      out.on('finish', () => { if (!failed) resolve(); });
      res.pipe(out);
    });
  } catch (err) {
    try { fs.unlinkSync(tmp); } catch { /* ignore */ }
    throw err;
  }
  if (total != null && bytes !== total) {
    try { fs.unlinkSync(tmp); } catch { /* ignore */ }
    throw new Error(`Incomplete download for ${url}: got ${bytes} of ${total} bytes`);
  }
  fs.rmSync(absDest, { force: true });
  fs.renameSync(tmp, absDest);
  if (onProgress) { try { onProgress(bytes, bytes); } catch { /* ignore */ } }
  return { path: absDest, bytes, sha256: hash.digest('hex'), contentType: String(res.headers['content-type'] || '') };
}
