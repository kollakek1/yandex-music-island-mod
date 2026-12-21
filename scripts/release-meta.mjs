#!/usr/bin/env node
// Release metadata helpers for the RuStore -> OriginOS Island mod CI.
//
// Tag convention:
//   v<sanitized upstreamVersionName>-<upstreamVersionCode>
// e.g. "2026.12.2 #177rur", 24026621 -> v2026.12.2-177rur-24026621
//
// Usage:
//   node scripts/release-meta.mjs --config config.json \
//     --version-code 24026621 --version-name '2026.12.2 #177rur' \
//     [--repository owner/repo] [--server-url https://github.com] [--github-output]

import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { readConfigFile, resolveVariants } from '../patcher/config.mjs';

/**
 * Minimal CLI parser: supports `--key value`, `--key=value` and boolean flags.
 * Returns an object where values are strings or `true` for flags without a value.
 */
export function parseArgs(argv) {
  const result = {};
  for (let index = 0; index < argv.length; index += 1) {
    const token = argv[index];
    if (!token.startsWith('--')) {
      throw new Error(`Неожиданный аргумент: ${token}`);
    }
    const equals = token.indexOf('=');
    if (equals !== -1) {
      result[token.slice(2, equals)] = token.slice(equals + 1);
      continue;
    }
    const key = token.slice(2);
    const next = argv[index + 1];
    if (next === undefined || next.startsWith('--')) {
      result[key] = true;
    } else {
      result[key] = next;
      index += 1;
    }
  }
  return result;
}

export function requireString(args, key) {
  const value = args[key];
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(`Не передан обязательный аргумент --${key}`);
  }
  const trimmed = value.trim();
  if (/[\r\n]/.test(trimmed)) {
    throw new Error(`Аргумент --${key} не должен содержать переводы строк`);
  }
  return trimmed;
}

export function optionalString(args, key) {
  const value = args[key];
  if (typeof value !== 'string') {
    return '';
  }
  return value.trim();
}

export function readJsonFile(filePath, label = filePath) {
  let raw;
  try {
    raw = readFileSync(filePath, 'utf8');
  } catch (error) {
    throw new Error(`Не удалось прочитать ${label} (${filePath}): ${error.message}`);
  }
  try {
    return JSON.parse(raw.replace(/^\uFEFF/, ''));
  } catch (error) {
    throw new Error(`Некорректный JSON в ${label} (${filePath}): ${error.message}`);
  }
}

export function loadConfig(configPath = 'config.json') {
  const rawConfig = readConfigFile(configPath);
  const variants = resolveVariants(rawConfig, configPath);
  const primary = variants[0];
  return {
    ...rawConfig,
    modPackage: primary.modPackage,
    tag: primary.tag,
    accountSuffix: primary.accountSuffix,
    outputApk: primary.outputApk,
    variants,
  };
}

/** All output package variants from a loaded (or raw) config. */
export function getVariants(config) {
  if (Array.isArray(config.variants) && config.variants.length > 0 && config.variants.every((v) => v && v.outputApk && v.title)) {
    return config.variants;
  }
  return resolveVariants(config, 'config.json');
}

export function normalizeVersionCode(value) {
  const text = String(value ?? '').trim();
  if (!/^[0-9]+$/.test(text)) {
    throw new Error(`versionCode должен быть целым положительным числом: ${JSON.stringify(value)}`);
  }
  const numeric = Number(text);
  if (!Number.isSafeInteger(numeric) || numeric <= 0) {
    throw new Error(`versionCode вне допустимого диапазона: ${JSON.stringify(value)}`);
  }
  return String(numeric);
}

export function normalizeVersionName(value) {
  if (typeof value !== 'string') {
    throw new Error('versionName должен быть строкой');
  }
  const name = value.trim();
  if (name === '') {
    throw new Error('versionName не должен быть пустым');
  }
  if (/[\r\n]/.test(name)) {
    throw new Error('versionName не должен содержать переводы строк');
  }
  return name;
}

/**
 * Makes a git-safe ASCII fragment from upstreamVersionName:
 * - any run of characters outside [A-Za-z0-9._-] becomes a single "-"
 * - repeated "-" and repeated "." are collapsed
 * - leading/trailing "-" and "." are trimmed
 * - empty result falls back to "version"
 */
export function sanitizeVersionName(versionName) {
  let sanitized = normalizeVersionName(versionName)
    .replace(/[^A-Za-z0-9._-]+/g, '-')
    .replace(/\.{2,}/g, '.')
    .replace(/-{2,}/g, '-')
    .replace(/^[-.]+/, '')
    .replace(/[-.]+$/, '');
  sanitized = sanitized
    .replace(/\.{2,}/g, '.')
    .replace(/-{2,}/g, '-')
    .replace(/^[-.]+/, '')
    .replace(/[-.]+$/, '');
  return sanitized || 'version';
}

export function buildReleaseTag(versionName, versionCode) {
  return `v${sanitizeVersionName(versionName)}-${normalizeVersionCode(versionCode)}`;
}

export function buildReleaseTitle(versionName, versionCode) {
  const name = normalizeVersionName(versionName);
  const code = normalizeVersionCode(versionCode);
  return `Яндекс Музыка ${name} — OriginOS Island mod (${code})`;
}

export function buildModVersionName(versionName, configTag) {
  const name = normalizeVersionName(versionName);
  if (typeof configTag !== 'string' || configTag.trim() === '') {
    throw new Error('config.json: поле "tag" должно быть непустой строкой');
  }
  return `${name} (Island ${configTag.trim()})`;
}

export function buildReleaseUrl({ repository = '', serverUrl = 'https://github.com', tag }) {
  const repo = String(repository).trim();
  if (!/^[^/\s]+\/[^/\s]+$/.test(repo)) {
    return '';
  }
  const base = String(serverUrl || 'https://github.com').trim().replace(/\/+$/, '');
  return `${base}/${repo}/releases/tag/${encodeURIComponent(tag)}`;
}

export function computeReleaseMeta({
  config,
  versionCode,
  versionName,
  repository = '',
  serverUrl = 'https://github.com',
}) {
  const name = normalizeVersionName(versionName);
  const code = normalizeVersionCode(versionCode);
  const tag = buildReleaseTag(name, code);
  const variants = getVariants(config).map((variant) => ({
    tag: variant.tag,
    modPackage: variant.modPackage,
    accountSuffix: variant.accountSuffix,
    outputApk: variant.outputApk,
    title: variant.title,
    modVersionName: buildModVersionName(name, variant.tag),
  }));
  return {
    versionCode: code,
    versionName: name,
    modVersionName: buildModVersionName(name, config.tag),
    tag,
    title: buildReleaseTitle(name, code),
    releaseUrl: buildReleaseUrl({ repository, serverUrl, tag }),
    variants,
  };
}

export function isMainModule(moduleUrl) {
  const entry = process.argv[1];
  if (!entry) {
    return false;
  }
  return moduleUrl === pathToFileURL(entry).href;
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/release-meta.mjs --config config.json \\',
      "         --version-code <code> --version-name '<name>' \\",
      '         [--repository owner/repo] [--server-url https://github.com] [--github-output]',
      '',
      'Writes tag, title, mod_version_name, release_url, variants (space-separated tags) and apk_files to GITHUB_OUTPUT when --github-output is set.',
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

  const configPath = optionalString(args, 'config') || 'config.json';
  const config = loadConfig(configPath);
  const meta = computeReleaseMeta({
    config,
    versionCode: requireString(args, 'version-code'),
    versionName: requireString(args, 'version-name'),
    repository: optionalString(args, 'repository') || process.env.GITHUB_REPOSITORY || '',
    serverUrl: optionalString(args, 'server-url') || process.env.GITHUB_SERVER_URL || 'https://github.com',
  });

  if (args['github-output']) {
    const outputFile = process.env.GITHUB_OUTPUT;
    if (!outputFile) {
      throw new Error('Флаг --github-output требует переменную окружения GITHUB_OUTPUT');
    }
    const lines = [
      `tag=${meta.tag}`,
      `title=${meta.title}`,
      `mod_version_name=${meta.modVersionName}`,
      `release_url=${meta.releaseUrl}`,
      `variants=${meta.variants.map((variant) => variant.tag).join(' ')}`,
      `apk_files=${meta.variants.map((variant) => variant.outputApk).join(' ')}`,
    ];
    appendFileSync(outputFile, `${lines.join('\n')}\n`, 'utf8');
  }

  process.stdout.write(`${JSON.stringify(meta, null, 2)}\n`);
}

if (isMainModule(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(`release-meta: ${error.message}`);
    process.exit(1);
  }
}
