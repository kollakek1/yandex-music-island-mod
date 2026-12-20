#!/usr/bin/env node
// Generates Russian release notes for a GitHub Release.
//
// Usage:
//   node scripts/release-notes.mjs --config config.json \
//     --version-code 24026621 --version-name '2026.12.2 #177rur' \
//     --sha256sums dist/SHA256SUMS.txt --output release-notes.md \
//     [--apk dist/YandexMusic-Island-apple-universal.apk] \
//     [--download-url <url>] [--release-url <url>] [--run-url <url>] \
//     [--commit <sha>] [--repository owner/repo]

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import {
  MOD_APK_NAME,
  computeReleaseMeta,
  isMainModule,
  loadConfig,
  optionalString,
  parseArgs,
  requireString,
} from './release-meta.mjs';

export function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes < 0) {
    return '';
  }
  const grouped = String(Math.trunc(bytes)).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
  const mib = (bytes / (1024 * 1024)).toFixed(2);
  return `${mib} МиБ (${grouped} байт)`;
}

export function parseSha256Sums(content, fileName = MOD_APK_NAME) {
  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line) {
      continue;
    }
    const match = line.match(/^([0-9a-fA-F]{64})\s+\*?(.+)$/);
    if (!match) {
      continue;
    }
    const listedName = match[2].trim();
    if (
      listedName === fileName ||
      listedName.endsWith(`/${fileName}`) ||
      listedName.endsWith(`\\${fileName}`)
    ) {
      return match[1].toLowerCase();
    }
  }
  throw new Error(`В файле контрольных сумм не найдена строка для ${fileName}`);
}

function inlineCode(value) {
  return `\`${String(value).replace(/`/g, "'")}\``;
}

function defaultRunUrl(serverUrl) {
  const repository = process.env.GITHUB_REPOSITORY || '';
  const runId = process.env.GITHUB_RUN_ID || '';
  if (!repository || !runId) {
    return '';
  }
  return `${String(serverUrl).replace(/\/+$/, '')}/${repository}/actions/runs/${runId}`;
}

export function renderReleaseNotes({
  config,
  meta,
  sha256,
  sizeBytes = null,
  downloadUrl = '',
  runUrl = '',
  commit = '',
  releaseUrl = '',
}) {
  const catalogUrl = `https://www.rustore.ru/catalog/app/${encodeURIComponent(config.upstreamPackage)}`;
  const sizeText = sizeBytes === null ? '' : ` — ${formatBytes(sizeBytes)}`;
  const upstreamAppLine =
    config.upstreamAppId === undefined || config.upstreamAppId === null
      ? ''
      : `, upstreamAppId ${inlineCode(config.upstreamAppId)}`;

  const lines = [
    `# Яндекс Музыка ${meta.versionName} — OriginOS Island mod (${meta.versionCode})`,
    '',
    'Неофициальная сборка Яндекс Музыки из RuStore, адаптированная под OriginOS Island.',
    '',
    '## Сборка',
    '',
    `- Версия Яндекс Музыки (upstream): ${inlineCode(meta.versionName)} (versionCode ${inlineCode(meta.versionCode)}${upstreamAppLine})`,
    `- Версия мода: ${inlineCode(meta.modVersionName)}`,
    `- Пакет мода: ${inlineCode(config.modPackage)} (исходный пакет: ${inlineCode(config.upstreamPackage)})`,
    `- Тег варианта: ${inlineCode(config.tag)}; суффикс аккаунта: ${inlineCode(config.accountSuffix)}`,
    `- Релизный тег: ${inlineCode(meta.tag)}`,
    `- APK: ${inlineCode(MOD_APK_NAME)}${sizeText}`,
    `- SHA-256: ${inlineCode(sha256)}`,
    '',
    '## Источник',
    '',
    `- Страница приложения в RuStore: <${catalogUrl}>`,
  ];

  if (downloadUrl) {
    lines.push(`- Прямая ссылка на APK из RuStore: ${inlineCode(downloadUrl)}`);
  }
  if (commit) {
    lines.push(`- Коммит сборки: ${inlineCode(commit)}`);
  }
  if (runUrl) {
    lines.push(`- Запуск workflow: <${runUrl}>`);
  }
  if (releaseUrl) {
    lines.push(`- Страница релиза: <${releaseUrl}>`);
  }

  lines.push(
    '',
    '## Что меняет мод',
    '',
    `- Пакет заменён на ${inlineCode(config.modPackage)} (вариант ${inlineCode(config.tag)}), чтобы OriginOS Island мог использовать Яндекс Музыку как совместимый медиаплеер.`,
    '- Применены smali-патчи проекта для OriginOS Island; оригинальный функционал Яндекс Музыки из APK RuStore сохранён.',
    '- Собран универсальный APK (один файл для всех поддерживаемых ABI).',
    '',
    '## Установка',
    '',
    `1. Скачайте ${inlineCode(MOD_APK_NAME)} из ассетов этого релиза.`,
    '2. При необходимости разрешите установку приложений из неизвестных источников.',
    '3. Установите APK. Если установка конфликтует с официальной Яндекс Музыкой или прежней версией мода, удалите конфликтующее приложение — его данные могут быть потеряны.',
    '4. Проверьте целостность файла по SHA-256 (см. ниже).',
    '',
    '## Важно',
    '',
    '- Это неофициальная сборка сообщества. Она не связана с Яндексом, RuStore и vivo/iQOO.',
    '- Мод не обходит подписку и не открывает платный контент: APK собирается из официального дистрибутива RuStore.',
    '- APK подписан ключом сборки проекта, а не ключом Яндекса. Если Android не даёт обновить мод поверх предыдущей версии, удалите старую версию (данные могут быть потеряны).',
    '- Работа интеграции с OriginOS Island зависит от устройства, версии OriginOS и прошивки.',
    '- Используйте сборку на свой риск и только в личных целях.',
    '',
    '## Проверка SHA-256',
    '',
    'Контрольная сумма также лежит в ассете `SHA256SUMS.txt` рядом с APK.',
    '',
    '- Linux/macOS: `sha256sum -c SHA256SUMS.txt`',
    `- Windows PowerShell: \`Get-FileHash .\\${MOD_APK_NAME} -Algorithm SHA256\``,
    '',
    `Ожидаемое значение: ${inlineCode(sha256)}`,
    '',
  );

  return lines.join('\n');
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/release-notes.mjs --config config.json \\',
      "         --version-code <code> --version-name '<name>' \\",
      '         --sha256sums dist/SHA256SUMS.txt --output release-notes.md \\',
      '         [--apk <path>] [--download-url <url>] [--release-url <url>] \\',
      '         [--run-url <url>] [--commit <sha>] [--repository owner/repo]',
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
  const versionCode = requireString(args, 'version-code');
  const versionName = requireString(args, 'version-name');
  const sumsPath = requireString(args, 'sha256sums');
  const outputPath = requireString(args, 'output');
  const serverUrl = optionalString(args, 'server-url') || process.env.GITHUB_SERVER_URL || 'https://github.com';
  const repository = optionalString(args, 'repository') || process.env.GITHUB_REPOSITORY || '';

  const meta = computeReleaseMeta({ config, versionCode, versionName, repository, serverUrl });

  let sumsContent;
  try {
    sumsContent = readFileSync(sumsPath, 'utf8');
  } catch (error) {
    throw new Error(`Не удалось прочитать ${sumsPath}: ${error.message}`);
  }
  const sha256 = parseSha256Sums(sumsContent, MOD_APK_NAME);

  const apkPath = optionalString(args, 'apk') || join(dirname(sumsPath), MOD_APK_NAME);
  let sizeBytes = null;
  if (existsSync(apkPath)) {
    const stats = statSync(apkPath);
    if (stats.isFile()) {
      sizeBytes = stats.size;
    }
  }

  const notes = renderReleaseNotes({
    config,
    meta,
    sha256,
    sizeBytes,
    downloadUrl: optionalString(args, 'download-url'),
    runUrl: optionalString(args, 'run-url') || defaultRunUrl(serverUrl),
    commit: optionalString(args, 'commit') || process.env.GITHUB_SHA || '',
    releaseUrl: optionalString(args, 'release-url') || meta.releaseUrl,
  });

  const outputAbsolute = resolve(outputPath);
  mkdirSync(dirname(outputAbsolute), { recursive: true });
  writeFileSync(outputAbsolute, notes.endsWith('\n') ? notes : `${notes}\n`, 'utf8');
  process.stdout.write(`release-notes: записан ${outputPath} (${meta.tag})\n`);
}

if (isMainModule(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(`release-notes: ${error.message}`);
    process.exit(1);
  }
}
