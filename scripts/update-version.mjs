#!/usr/bin/env node
// Updates version.json after a successful GitHub Release.
// Keeps deterministic key order, existing indentation and unknown extra keys.
//
// Usage:
//   node scripts/update-version.mjs --file version.json --config config.json \
//     --version-code 24026621 --version-name '2026.12.2 #177rur' \
//     --sha256 <64 hex> --size <bytes> --release-url <url> \
//     [--repository owner/repo] [--updated-at <ISO date>]

import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import {
  computeReleaseMeta,
  isMainModule,
  loadConfig,
  optionalString,
  parseArgs,
  requireString,
} from './release-meta.mjs';

export const VERSION_KEYS = [
  'upstreamVersionCode',
  'upstreamVersionName',
  'modVersionName',
  'sha256',
  'size',
  'releaseTag',
  'releaseUrl',
  'updatedAt',
];

export function detectIndent(raw) {
  const match = raw.match(/^[ \t]*\{\r?\n([ \t]+)"/m);
  return match ? match[1] : 2;
}

export function mergeVersionJson(existing, record) {
  const merged = {};
  for (const key of VERSION_KEYS) {
    merged[key] = record[key];
  }
  if (existing && typeof existing === 'object' && !Array.isArray(existing)) {
    for (const [key, value] of Object.entries(existing)) {
      if (!(key in merged)) {
        merged[key] = value;
      }
    }
  }
  return merged;
}

export function buildVersionRecord({
  config,
  versionCode,
  versionName,
  sha256,
  size,
  releaseUrl = '',
  repository = '',
  serverUrl = 'https://github.com',
  updatedAt = '',
}) {
  const meta = computeReleaseMeta({ config, versionCode, versionName, repository, serverUrl });

  const normalizedSha = String(sha256 ?? '').trim().toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(normalizedSha)) {
    throw new Error('--sha256 должен быть SHA-256 в hex (64 символа)');
  }

  const sizeText = String(size ?? '').trim();
  if (!/^[0-9]+$/.test(sizeText)) {
    throw new Error('--size должен быть целым числом байт');
  }
  const sizeNumber = Number(sizeText);
  if (!Number.isSafeInteger(sizeNumber) || sizeNumber <= 0) {
    throw new Error('--size должен быть положительным целым числом байт');
  }

  const finalReleaseUrl = String(releaseUrl).trim() || meta.releaseUrl;
  let parsedUrl;
  try {
    parsedUrl = new URL(finalReleaseUrl);
  } catch {
    throw new Error(`Некорректный URL релиза: ${JSON.stringify(finalReleaseUrl)}`);
  }
  if (parsedUrl.protocol !== 'https:' && parsedUrl.protocol !== 'http:') {
    throw new Error(`URL релиза должен начинаться с http(s)://: ${finalReleaseUrl}`);
  }

  const updatedAtText = String(updatedAt).trim() || new Date().toISOString();
  const date = new Date(updatedAtText);
  if (Number.isNaN(date.getTime())) {
    throw new Error(`Некорректная дата --updated-at: ${JSON.stringify(updatedAtText)}`);
  }

  return {
    upstreamVersionCode: Number(meta.versionCode),
    upstreamVersionName: meta.versionName,
    modVersionName: meta.modVersionName,
    sha256: normalizedSha,
    size: sizeNumber,
    releaseTag: meta.tag,
    releaseUrl: finalReleaseUrl,
    updatedAt: date.toISOString(),
  };
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/update-version.mjs --file version.json --config config.json \\',
      "         --version-code <code> --version-name '<name>' \\",
      '         --sha256 <64 hex> --size <bytes> --release-url <url> \\',
      '         [--repository owner/repo] [--updated-at <ISO date>]',
      '',
    ].join('\n'),
  );
}

function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help) {
    printUsage();
    return;
  }

  const filePath = optionalString(args, 'file') || 'version.json';
  const configPath = optionalString(args, 'config') || 'config.json';
  const config = loadConfig(configPath);

  let raw = '';
  let existing = {};
  if (existsSync(filePath)) {
    raw = readFileSync(filePath, 'utf8');
    if (raw.replace(/^\uFEFF/, '').trim() !== '') {
      try {
        existing = JSON.parse(raw.replace(/^\uFEFF/, ''));
      } catch (error) {
        throw new Error(`Некорректный JSON в ${filePath}: ${error.message}`);
      }
    }
  }
  if (existing === null || typeof existing !== 'object' || Array.isArray(existing)) {
    throw new Error(`${filePath} должен содержать JSON-объект`);
  }

  const record = buildVersionRecord({
    config,
    versionCode: requireString(args, 'version-code'),
    versionName: requireString(args, 'version-name'),
    sha256: requireString(args, 'sha256'),
    size: requireString(args, 'size'),
    releaseUrl: optionalString(args, 'release-url'),
    repository: optionalString(args, 'repository') || process.env.GITHUB_REPOSITORY || '',
    serverUrl: optionalString(args, 'server-url') || process.env.GITHUB_SERVER_URL || 'https://github.com',
    updatedAt: optionalString(args, 'updated-at'),
  });

  const merged = mergeVersionJson(existing, record);
  const indent = raw ? detectIndent(raw) : 2;
  const nextContent = `${JSON.stringify(merged, null, indent)}\n`;
  writeFileSync(filePath, nextContent, 'utf8');

  process.stdout.write(`${JSON.stringify({ file: filePath, ...record }, null, 2)}\n`);
}

if (isMainModule(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(`update-version: ${error.message}`);
    process.exit(1);
  }
}
