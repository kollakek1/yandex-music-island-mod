#!/usr/bin/env node
// Collects built APK artifacts for all config variants: verifies files, computes SHA-256/size,
// writes SHA256SUMS.txt and artifacts.json, and emits GitHub outputs.
//
// Usage:
//   node scripts/collect-artifacts.mjs --config config.json --dist dist \
//     [--output dist/artifacts.json] [--min-size-bytes <n>] [--github-output]
//
// Outputs (with --github-output): sha256 (primary variant), size (primary variant bytes),
// apk_count, apk_files (space-separated file names).

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import {
  isMainModule,
  loadConfig,
  optionalString,
  parseArgs,
  requireString,
} from './release-meta.mjs';

export const MIN_APK_BYTES = 10 * 1024 * 1024;

export function sha256File(filePath) {
  const hash = crypto.createHash('sha256');
  const fd = fs.openSync(filePath, 'r');
  try {
    const buf = Buffer.allocUnsafe(1024 * 1024);
    let read;
    while ((read = fs.readSync(fd, buf, 0, buf.length, null)) > 0) {
      hash.update(buf.subarray(0, read));
    }
  } finally {
    fs.closeSync(fd);
  }
  return hash.digest('hex');
}

export function collectArtifacts({ config, distDir, minSizeBytes = MIN_APK_BYTES }) {
  const distAbs = path.resolve(distDir);
  if (!fs.existsSync(distAbs) || !fs.statSync(distAbs).isDirectory()) {
    throw new Error(`Каталог сборки не найден: ${distAbs}`);
  }
  const artifacts = [];
  for (const variant of config.variants) {
    const filePath = path.join(distAbs, variant.outputApk);
    if (!fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) {
      throw new Error(`APK варианта "${variant.tag}" не найден: ${filePath}`);
    }
    const size = fs.statSync(filePath).size;
    if (size < minSizeBytes) {
      throw new Error(`APK варианта "${variant.tag}" слишком маленький: ${size} байт (ожидается не менее ${minSizeBytes}).`);
    }
    artifacts.push({
      tag: variant.tag,
      modPackage: variant.modPackage,
      accountSuffix: variant.accountSuffix,
      title: variant.title,
      file: variant.outputApk,
      sha256: sha256File(filePath),
      size,
    });
  }
  return artifacts;
}

export function writeArtifactFiles({ distDir, artifacts }) {
  const distAbs = path.resolve(distDir);
  const sumsPath = path.join(distAbs, 'SHA256SUMS.txt');
  const sumsContent = artifacts.map((a) => `${a.sha256}  ${a.file}`).join('\n') + '\n';
  fs.writeFileSync(sumsPath, sumsContent, 'utf8');
  const artifactsPath = path.join(distAbs, 'artifacts.json');
  fs.writeFileSync(artifactsPath, `${JSON.stringify({ artifacts }, null, 2)}\n`, 'utf8');
  return { sumsPath, artifactsPath };
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/collect-artifacts.mjs --config config.json --dist dist \\',
      '         [--output dist/artifacts.json] [--min-size-bytes <n>] [--github-output]',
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
  const distDir = requireString(args, 'dist');
  const config = loadConfig(configPath);
  const minSizeText = optionalString(args, 'min-size-bytes');
  const minSizeBytes = minSizeText === '' ? MIN_APK_BYTES : Number(minSizeText);
  if (!Number.isSafeInteger(minSizeBytes) || minSizeBytes < 0) {
    throw new Error(`Некорректный --min-size-bytes: ${JSON.stringify(minSizeText)}`);
  }

  const artifacts = collectArtifacts({ config, distDir, minSizeBytes });
  const outputPath = optionalString(args, 'output');
  const distAbs = path.resolve(distDir);
  if (outputPath && path.resolve(outputPath) !== path.join(distAbs, 'artifacts.json')) {
    const abs = path.resolve(outputPath);
    fs.mkdirSync(path.dirname(abs), { recursive: true });
    fs.writeFileSync(abs, `${JSON.stringify({ artifacts }, null, 2)}\n`, 'utf8');
  }
  const { sumsPath, artifactsPath } = writeArtifactFiles({ distDir: distAbs, artifacts });

  const primary = artifacts[0];
  if (args['github-output']) {
    const outputFile = process.env.GITHUB_OUTPUT;
    if (!outputFile) {
      throw new Error('Флаг --github-output требует переменную окружения GITHUB_OUTPUT');
    }
    const lines = [
      `sha256=${primary.sha256}`,
      `size=${primary.size}`,
      `apk_count=${artifacts.length}`,
      `apk_files=${artifacts.map((a) => a.file).join(' ')}`,
    ];
    fs.appendFileSync(outputFile, `${lines.join('\n')}\n`, 'utf8');
  }

  process.stdout.write(`${JSON.stringify({ artifacts, sums: sumsPath, artifacts_file: artifactsPath }, null, 2)}\n`);
}

if (isMainModule(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(`collect-artifacts: ${error.message}`);
    process.exit(1);
  }
}
