#!/usr/bin/env node
// check-rustore.mjs — check RuStore for a new upstream version of the app and optionally download it.
//
// Usage:
//   node patcher/check-rustore.mjs --config <config.json> [--version-file <version.json>]
//                                  [--download <path>] [--whats-new-file <path>] [--force]
//                                  [--github-output] [--write-version <path>] [--json]
//
// Contract:
//   --config <config.json>       default: config.json (fields: upstreamPackage, upstreamAppId, variants/modPackage, tag, accountSuffix)
//   --version-file <version.json> optional previous state (fields: upstreamVersionCode, upstreamVersionName)
//   --download <path>            optional target file; downloaded only when changed/forced/target missing
//   --whats-new-file <path>      optional: write RuStore "whatsNew" changelog text (empty file if absent)
//   --force                      treat as changed and re-download even if version matches
//   --github-output              append changed/version_code/version_name/version_key/download_url/file_size to $GITHUB_OUTPUT
//   --write-version <path>       optional: write new version.json (call after a successful build)
//   --json                       print only the machine-readable summary JSON on stdout
//
// version_key = "<versionCode>-<sanitized versionName>", where sanitized versionName replaces every run of
// characters outside [A-Za-z0-9._-] with "_" and trims leading/trailing "_" (e.g. "24026621-2026.12.2_177rur").
// versionName is part of the key because RuStore can ship a new build under the same versionCode
// (e.g. #177gpr -> #177rur both have versionCode 24026621).
//
// Exit code: 0 both when changed and when unchanged; non-zero on errors (network/config/multiple split URLs).

import fs from 'node:fs';
import path from 'node:path';
import {
  insecureTlsFromEnv,
  getOverallInfo,
  getDownloadLink,
  resolveDownloadTarget,
  headContentLength,
  downloadFile,
} from './rustore.mjs';
import { readConfigFile, resolveVariants } from './config.mjs';
import { formatBytes } from './util.mjs';

export function makeVersionKey(versionCode, versionName) {
  const sanitized = String(versionName ?? '')
    .normalize('NFKD')
    .replace(/[^A-Za-z0-9._-]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .replace(/_+/g, '_');
  return `${String(versionCode ?? '').trim()}-${sanitized}`;
}

function parseArgs(argv) {
  const opts = {
    config: 'config.json',
    versionFile: null,
    download: null,
    whatsNewFile: null,
    force: false,
    githubOutput: false,
    writeVersion: null,
    json: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const next = () => {
      if (i + 1 >= argv.length) throw new Error(`missing value for ${a}`);
      return argv[++i];
    };
    switch (a) {
      case '--config': opts.config = next(); break;
      case '--version-file': opts.versionFile = next(); break;
      case '--download': opts.download = next(); break;
      case '--whats-new-file': opts.whatsNewFile = next(); break;
      case '--force': opts.force = true; break;
      case '--github-output': opts.githubOutput = true; break;
      case '--write-version': opts.writeVersion = next(); break;
      case '--json': opts.json = true; break;
      case '--help': case '-h': opts.help = true; break;
      default: throw new Error(`unknown argument: ${a}`);
    }
  }
  return opts;
}

function readJsonIfExists(file) {
  try {
    if (!fs.existsSync(file)) return null;
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch (e) {
    throw new Error(`cannot parse ${file}: ${e.message}`);
  }
}

function loadConfig(file) {
  const cfg = readConfigFile(file);
  for (const k of ['upstreamAppId']) {
    if (cfg[k] === undefined || cfg[k] === null) throw new Error(`config ${file}: missing field "${k}"`);
  }
  const variants = resolveVariants(cfg, file);
  const primary = variants[0];
  return {
    ...cfg,
    modPackage: primary.modPackage,
    tag: primary.tag,
    accountSuffix: primary.accountSuffix,
    outputApk: primary.outputApk,
    variants,
  };
}

function normalizeChangelog(text) {
  return String(text ?? '')
    .replace(/^\uFEFF/, '')
    .replace(/\r\n?/g, '\n')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

function appendGithubOutput(kv) {
  const outFile = process.env.GITHUB_OUTPUT;
  if (!outFile) return false;
  const lines = Object.entries(kv).map(([k, v]) => `${k}=${String(v ?? '').replace(/[\r\n]+/g, ' ')}\n`).join('');
  fs.appendFileSync(outFile, lines, { encoding: 'utf8' });
  return true;
}

async function main() {
  let opts;
  try { opts = parseArgs(process.argv.slice(2)); } catch (e) { console.error('ERROR: ' + e.message); process.exit(2); }
  if (opts.help) {
    console.log('usage: node patcher/check-rustore.mjs --config <config.json> [--version-file <version.json>] [--download <path>] [--whats-new-file <path>] [--force] [--github-output] [--write-version <path>] [--json]');
    return;
  }
  const log = opts.json ? () => {} : (m) => console.log(`[check-rustore] ${m}`);
  const insecureTls = insecureTlsFromEnv();

  const cfg = loadConfig(opts.config);
  const prev = opts.versionFile ? readJsonIfExists(opts.versionFile) : null;

  log(`upstream package: ${cfg.upstreamPackage} (appId ${cfg.upstreamAppId}), variants: ${cfg.variants.map((v) => `${v.tag}=${v.modPackage}`).join(', ')}`);
  if (insecureTls) log('TLS verification disabled for this run (RUSTORE_TLS_INSECURE / NODE_TLS_REJECT_UNAUTHORIZED=0)');

  // 1. overallInfo (versionName, appId, ...)
  const info = await getOverallInfo(cfg.upstreamPackage, { insecureTls });
  const infoBody = info && typeof info === 'object' && info.body && typeof info.body === 'object' ? info.body : info;
  if (!infoBody || typeof infoBody !== 'object') throw new Error('unexpected overallInfo response');
  if (infoBody.packageName && infoBody.packageName !== cfg.upstreamPackage) {
    throw new Error(`overallInfo returned packageName "${infoBody.packageName}", expected "${cfg.upstreamPackage}"`);
  }
  const appId = infoBody.appId ?? cfg.upstreamAppId;
  if (String(appId) !== String(cfg.upstreamAppId)) {
    log(`WARNING: config upstreamAppId=${cfg.upstreamAppId} differs from overallInfo appId=${appId}; using ${appId}`);
  }

  // 2. download-link (versionCode, downloadUrls)
  const dl = await getDownloadLink(appId, { insecureTls });
  const dlBody = dl && typeof dl === 'object' && dl.body && typeof dl.body === 'object' ? dl.body : dl;
  const versionCode = dlBody.versionCode ?? infoBody.versionCode ?? infoBody.verCode;
  const versionName = infoBody.versionName ?? dlBody.versionName;
  if (versionCode === undefined || versionCode === null || versionCode === '') throw new Error('RuStore response did not include versionCode');
  if (!versionName) throw new Error('RuStore overallInfo did not include versionName');
  const versionKey = makeVersionKey(versionCode, versionName);
  const whatsNew = normalizeChangelog(infoBody.whatsNew);

  if (opts.whatsNewFile) {
    const wv = path.resolve(opts.whatsNewFile);
    fs.mkdirSync(path.dirname(wv), { recursive: true });
    fs.writeFileSync(wv, whatsNew ? `${whatsNew}\n` : '', 'utf8');
    log(whatsNew ? `wrote RuStore changelog (${whatsNew.length} chars) to ${wv}` : `RuStore has no whatsNew changelog for this version; wrote empty ${wv}`);
  }

  const target = resolveDownloadTarget(dlBody.downloadUrls);
  if (target.kind === 'split') {
    console.error(`[check-rustore] RuStore returned ${target.urls.length} download URLs (split APKs), but the auto-patcher expects a single universal APK:`);
    for (const u of target.urls) console.error(`  - ${u.url} (size=${u.size} hash=${u.hash})`);
    console.error('[check-rustore] ERROR: split delivery is not supported; upstream distribution format changed.');
    process.exit(1);
  }

  const apkUrl = target.url;
  let fileSize = null;
  const headSize = await headContentLength(apkUrl, { insecureTls });
  if (headSize != null) fileSize = headSize;
  else if (target.listedSize != null) fileSize = target.listedSize;
  else if (infoBody.fileSize != null) fileSize = Number(infoBody.fileSize);
  if (target.kind === 'apk-from-zip') {
    log(`download-link returned a universal .zip URL; using .apk twin: ${apkUrl}`);
    log(`listed .zip size=${target.listedSize ?? '?'} (${formatBytes(target.listedSize)}), .apk size=${fileSize ?? '?'} (${formatBytes(fileSize)})`);
    if (headSize == null) log('WARNING: HEAD on the .apk twin failed; file_size falls back to the listed .zip size (actual .apk size differs)');
  }

  // 3. compare with previous state
  const prevCode = prev ? prev.upstreamVersionCode : undefined;
  const prevName = prev ? prev.upstreamVersionName : undefined;
  const sameVersion = prev != null
    && prevCode !== undefined && prevCode !== null
    && prevName !== undefined && prevName !== null
    && String(prevCode) === String(versionCode)
    && String(prevName) === String(versionName);
  const changed = !!opts.force || !sameVersion;

  log(`upstream version: ${versionName} (versionCode ${versionCode})`);
  log(`version_key: ${versionKey}`);
  if (prev == null) log(`previous version: none${opts.versionFile ? ` (${opts.versionFile} missing)` : ''}`);
  else log(`previous version: ${prevName} (versionCode ${prevCode}) -> ${changed ? 'CHANGED' : 'unchanged'}`);
  if (opts.force) log('--force: treating as changed');

  // 4. optional download
  let downloaded = null;
  if (opts.download) {
    const destAbs = path.resolve(opts.download);
    const exists = fs.existsSync(destAbs);
    if (changed || !exists) {
      log(`downloading ${apkUrl} -> ${destAbs}`);
      let lastPct = -1;
      const res = await downloadFile(apkUrl, destAbs, {
        insecureTls,
        onProgress: (got, total) => {
          if (!opts.json && total) {
            const pct = Math.floor((got / total) * 100);
            if (pct >= lastPct + 20 || pct === 100) { lastPct = pct; log(`  ${pct}% (${formatBytes(got)} / ${formatBytes(total)})`); }
          }
        },
      });
      downloaded = { path: destAbs, bytes: res.bytes, sha256: res.sha256 };
      log(`downloaded ${res.bytes} bytes (${formatBytes(res.bytes)}), sha256=${res.sha256}`);
      if (fileSize == null) fileSize = res.bytes;
    } else {
      log(`download skipped: version unchanged and ${destAbs} already exists (use --force to re-download)`);
      downloaded = { path: destAbs, bytes: fs.statSync(destAbs).size, sha256: null, skipped: true };
    }
  }

  // 5. optional version-file writer (use after a successful build)
  if (opts.writeVersion) {
    const codeOut = /^\d+$/.test(String(versionCode)) && Number.isSafeInteger(Number(versionCode)) ? Number(versionCode) : String(versionCode);
    const doc = {
      upstreamVersionCode: codeOut,
      upstreamVersionName: String(versionName),
      versionKey,
      upstreamPackage: cfg.upstreamPackage,
      upstreamAppId: appId,
      downloadUrl: apkUrl,
      fileSize,
      checkedAt: new Date().toISOString(),
    };
    const wv = path.resolve(opts.writeVersion);
    fs.mkdirSync(path.dirname(wv), { recursive: true });
    fs.writeFileSync(wv, JSON.stringify(doc, null, 2) + '\n', 'utf8');
    log(`wrote version file ${wv}`);
  }

  const summary = {
    changed,
    version_code: String(versionCode),
    version_name: String(versionName),
    version_key: versionKey,
    download_url: apkUrl,
    file_size: fileSize == null ? '' : String(fileSize),
    upstream_package: cfg.upstreamPackage,
    upstream_app_id: String(appId),
    mod_package: cfg.modPackage,
    tag: cfg.tag,
    variants: cfg.variants.map((v) => ({ tag: v.tag, mod_package: v.modPackage, output_apk: v.outputApk })),
    whats_new: whatsNew,
    download_kind: target.kind,
    listed_url: target.listedUrl ?? null,
    listed_size: target.listedSize ?? null,
    downloaded,
  };

  if (opts.githubOutput) {
    const ok = appendGithubOutput({
      changed: changed ? 'true' : 'false',
      version_code: summary.version_code,
      version_name: summary.version_name,
      version_key: summary.version_key,
      download_url: summary.download_url,
      file_size: summary.file_size,
    });
    if (!opts.json) log(ok ? `wrote GitHub outputs to ${process.env.GITHUB_OUTPUT}` : '--github-output set, but GITHUB_OUTPUT is not set; skipping');
  }

  if (opts.json) {
    console.log(JSON.stringify(summary, null, 2));
  } else {
    log(`RESULT changed=${summary.changed} version_code=${summary.version_code} version_name="${summary.version_name}" version_key=${summary.version_key} file_size=${summary.file_size}`);
  }
}

main().catch((err) => {
  console.error('[check-rustore] ERROR: ' + (err && err.message ? err.message : String(err)));
  process.exit(1);
});
