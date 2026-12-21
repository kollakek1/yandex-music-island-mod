// config.mjs — config.json loading + multi-package variant resolution.
// Shared by patcher/build.mjs, patcher/check-rustore.mjs and scripts/*.mjs.
//
// config.json keeps top-level modPackage/tag/accountSuffix/outputApk for backward compatibility
// (they mirror the primary variant, variants[0]) and may declare several output packages:
//
//   "excludedPackages": ["com.kugou.android", "com.hiby.music"],
//   "variants": [
//     { "modPackage": "com.apple.android.music", "tag": "apple", "accountSuffix": "apple",
//       "outputApk": "YandexMusic-Island-apple-universal.apk", "title": "Apple Music" },
//     ...
//   ]
//
// If "variants" is absent, a single variant is built from the top-level fields.

import fs from 'node:fs';

export function defaultOutputApk(tag) {
  return `YandexMusic-Island-${tag}-universal.apk`;
}

function isNonEmptyLine(value) {
  return typeof value === 'string' && value.trim() !== '' && !/[\r\n]/.test(value);
}

/** Read and parse config JSON (no variant validation). */
export function readConfigFile(file) {
  if (!fs.existsSync(file)) throw new Error(`config file not found: ${file}`);
  let cfg;
  try {
    cfg = JSON.parse(fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, ''));
  } catch (e) {
    throw new Error(`invalid JSON in ${file}: ${e.message}`);
  }
  if (cfg === null || typeof cfg !== 'object' || Array.isArray(cfg)) {
    throw new Error(`config ${file}: expected a JSON object`);
  }
  return cfg;
}

function normalizeVariant(raw, index, cfg, file, excluded) {
  const where = `config ${file}: variants[${index}]`;
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error(`${where} must be an object`);
  }
  for (const key of ['modPackage', 'tag', 'accountSuffix']) {
    if (!isNonEmptyLine(raw[key])) {
      throw new Error(`${where}.${key} must be a non-empty single-line string`);
    }
  }
  const modPackage = raw.modPackage.trim();
  const tag = raw.tag.trim();
  const accountSuffix = raw.accountSuffix.trim();
  const outputApk = raw.outputApk === undefined || raw.outputApk === null
    ? defaultOutputApk(tag)
    : (typeof raw.outputApk === 'string' ? raw.outputApk.trim() : '');
  if (!isNonEmptyLine(outputApk) || /[\\/]/.test(outputApk) || outputApk === '.' || outputApk === '..') {
    throw new Error(`${where}.outputApk must be a plain file name (no path separators)`);
  }
  if (!outputApk.endsWith('.apk')) {
    throw new Error(`${where}.outputApk must end with ".apk": ${outputApk}`);
  }
  if (!/^[A-Za-z0-9._-]+$/.test(tag)) {
    throw new Error(`${where}.tag may contain only [A-Za-z0-9._-]: ${tag}`);
  }
  if (excluded.includes(modPackage)) {
    throw new Error(`${where}.modPackage "${modPackage}" is listed in excludedPackages (cooperative/incompatible package)`);
  }
  if (modPackage === cfg.upstreamPackage) {
    throw new Error(`${where}.modPackage must differ from upstreamPackage "${cfg.upstreamPackage}"`);
  }
  const title = typeof raw.title === 'string' && raw.title.trim() !== '' ? raw.title.trim() : tag;
  return { modPackage, tag, accountSuffix, outputApk, title };
}

/**
 * Resolve and validate all build variants. Returns a normalized array of
 * { modPackage, tag, accountSuffix, outputApk, title }. variants[0] is the primary variant.
 */
export function resolveVariants(cfg, file = 'config.json') {
  if (!cfg || typeof cfg !== 'object') throw new Error(`config ${file}: expected a JSON object`);
  if (!isNonEmptyLine(cfg.upstreamPackage)) {
    throw new Error(`config ${file}: field "upstreamPackage" must be a non-empty string`);
  }
  const excluded = Array.isArray(cfg.excludedPackages)
    ? cfg.excludedPackages.filter((v) => typeof v === 'string').map((v) => v.trim())
    : [];

  let variants;
  if (Array.isArray(cfg.variants) && cfg.variants.length > 0) {
    variants = cfg.variants.map((raw, index) => normalizeVariant(raw, index, cfg, file, excluded));
  } else {
    variants = [normalizeVariant({
      modPackage: cfg.modPackage,
      tag: cfg.tag,
      accountSuffix: cfg.accountSuffix,
      outputApk: cfg.outputApk,
      title: cfg.title,
    }, 0, cfg, file, excluded)];
  }

  const seenTags = new Set();
  const seenPackages = new Set();
  const seenFiles = new Set();
  for (const v of variants) {
    if (seenTags.has(v.tag)) throw new Error(`config ${file}: duplicate variant tag "${v.tag}"`);
    if (seenPackages.has(v.modPackage)) throw new Error(`config ${file}: duplicate variant modPackage "${v.modPackage}"`);
    if (seenFiles.has(v.outputApk)) throw new Error(`config ${file}: duplicate variant outputApk "${v.outputApk}"`);
    seenTags.add(v.tag);
    seenPackages.add(v.modPackage);
    seenFiles.add(v.outputApk);
  }

  // Top-level fields mirror the primary variant; reject drift between the two.
  const primary = variants[0];
  for (const key of ['modPackage', 'tag', 'accountSuffix']) {
    if (cfg[key] !== undefined && cfg[key] !== primary[key]) {
      throw new Error(`config ${file}: top-level "${key}" (${JSON.stringify(cfg[key])}) must match variants[0].${key} (${JSON.stringify(primary[key])})`);
    }
  }
  if (cfg.outputApk !== undefined && cfg.outputApk !== primary.outputApk) {
    throw new Error(`config ${file}: top-level "outputApk" (${JSON.stringify(cfg.outputApk)}) must match variants[0].outputApk (${JSON.stringify(primary.outputApk)})`);
  }
  return variants;
}

/** Find a variant by tag, or throw a helpful error. */
export function findVariant(variants, tag) {
  const found = variants.find((v) => v.tag === tag);
  if (!found) {
    throw new Error(`unknown variant "${tag}"; available variants: ${variants.map((v) => v.tag).join(', ')}`);
  }
  return found;
}
