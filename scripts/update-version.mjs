#!/usr/bin/env node
// Updates version.json after a successful GitHub Release.
// Keeps deterministic key order, existing indentation and unknown extra keys.
//
// Usage:
//   node scripts/update-version.mjs --file version.json --config config.json \
//     --version-code 24026621 --version-name '2026.12.2 #177rur' \
//     --artifacts-file dist/artifacts.json --release-url <url> \
//     [--repository owner/repo] [--updated-at <ISO date>]
//
// Without --artifacts-file, --sha256 and --size are required (single-APK backward compatibility).

import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import {
  computeReleaseMeta,
  isMainModule,
  loadConfig,
  optionalString,
  parseArgs,
  readJsonFile,
  requireString,
} from './release-meta.mjs';

export const VERSION_KEYS = [
  'upstreamVersionCode',
  'upstreamVersionName',
  'modVersionName',
  'sha256',
  'size',
  'variants',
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
    if (record[key] !== undefined) {
      merged[key] = record[key];
    }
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

function normalizeSha256(value, label) {
  const normalized = String(value ?? '').trim().toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(normalized)) {
    throw new Error(`${label} должен быть SHA-256 в hex (64 символа)`);
  }
  return normalized;
}

function normalizeSize(value, label) {
  const text = String(value ?? '').trim();
  if (!/^[0-9]+$/.test(text)) {
    throw new Error(`${label} должен быть целым числом байт`);
  }
  const numeric = Number(text);
  if (!Number.isSafeInteger(numeric) || numeric <= 0) {
    throw new Error(`${label} должен быть положительным целым числом байт`);
  }
  return numeric;
}

export function normalizeArtifacts(rawArtifacts) {
  if (!Array.isArray(rawArtifacts) || rawArtifacts.length === 0) {
    throw new Error('Список артефактов пуст или не является массивом');
  }
  const seenTags = new Set();
  const seenFiles = new Set();
  return rawArtifacts.map((entry, index) => {
    const label = `Артефакт #${index + 1}`;
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) {
      throw new Error(`${label}: ожидается объект`);
    }
    const tag = String(entry.tag ?? '').trim();
    const modPackage = String(entry.modPackage ?? entry.package ?? '').trim();
    const file = String(entry.file ?? '').trim();
    if (!tag) throw new Error(`${label}: не указан tag`);
    if (!modPackage) throw new Error(`${label}: не указан modPackage`);
    if (!file || /[\\/]/.test(file)) throw new Error(`${label}: некорректное имя файла ${JSON.stringify(file)}`);
    if (seenTags.has(tag)) throw new Error(`${label}: повторяется tag "${tag}"`);
    if (seenFiles.has(file)) throw new Error(`${label}: повторяется файл "${file}"`);
    seenTags.add(tag);
    seenFiles.add(file);
    return {
      tag,
      modPackage,
      file,
      sha256: normalizeSha256(entry.sha256, `${label}: sha256`),
      size: normalizeSize(entry.size, `${label}: size`),
    };
  });
}

export function buildVersionRecord({
  config,
  versionCode,
  versionName,
  sha256,
  size,
  artifacts = null,
  releaseUrl = '',
  repository = '',
  serverUrl = 'https://github.com',
  updatedAt = '',
}) {
  const meta = computeReleaseMeta({ config, versionCode, versionName, repository, serverUrl });

  const normalizedArtifacts = artifacts === null || artifacts === undefined ? null : normalizeArtifacts(artifacts);
  let normalizedSha;
  let sizeNumber;
  if (normalizedArtifacts) {
    const primary =
      normalizedArtifacts.find((a) => a.tag === config.tag && a.modPackage === config.modPackage) ||
      normalizedArtifacts[0];
    normalizedSha = primary.sha256;
    sizeNumber = primary.size;
    const explicitSha = String(sha256 ?? '').trim();
    if (explicitSha !== '') {
      const parsedSha = normalizeSha256(explicitSha, '--sha256');
      if (parsedSha !== normalizedSha) {
        throw new Error(`--sha256 (${parsedSha}) не совпадает с SHA-256 основного артефакта (${normalizedSha})`);
      }
    }
    const explicitSize = String(size ?? '').trim();
    if (explicitSize !== '') {
      const parsedSize = normalizeSize(explicitSize, '--size');
      if (parsedSize !== sizeNumber) {
        throw new Error(`--size (${parsedSize}) не совпадает с размером основного артефакта (${sizeNumber})`);
      }
    }
  } else {
    normalizedSha = normalizeSha256(sha256, '--sha256');
    sizeNumber = normalizeSize(size, '--size');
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

  const record = {
    upstreamVersionCode: Number(meta.versionCode),
    upstreamVersionName: meta.versionName,
    modVersionName: meta.modVersionName,
    sha256: normalizedSha,
    size: sizeNumber,
  };
  if (normalizedArtifacts) {
    record.variants = normalizedArtifacts;
  }
  record.releaseTag = meta.tag;
  record.releaseUrl = finalReleaseUrl;
  record.updatedAt = date.toISOString();
  return record;
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/update-version.mjs --file version.json --config config.json \\',
      "         --version-code <code> --version-name '<name>' \\",
      '         [--artifacts-file dist/artifacts.json] [--sha256 <64 hex>] [--size <bytes>] \\',
      '         --release-url <url> [--repository owner/repo] [--updated-at <ISO date>]',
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

  let artifacts = null;
  const artifactsFile = optionalString(args, 'artifacts-file');
  if (artifactsFile) {
    const parsed = readJsonFile(artifactsFile, 'artifacts.json');
    artifacts = Array.isArray(parsed) ? parsed : (parsed && Array.isArray(parsed.artifacts) ? parsed.artifacts : null);
    if (!artifacts) {
      throw new Error(`${artifactsFile}: нет списка artifacts`);
    }
  }

  const record = buildVersionRecord({
    config,
    versionCode: requireString(args, 'version-code'),
    versionName: requireString(args, 'version-name'),
    sha256: optionalString(args, 'sha256'),
    size: optionalString(args, 'size'),
    artifacts,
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
