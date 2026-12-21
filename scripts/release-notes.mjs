#!/usr/bin/env node
// Generates Russian release notes for a GitHub Release (multi-package APK variants +
// upstream RuStore changelog).
//
// Usage:
//   node scripts/release-notes.mjs --config config.json \
//     --version-code 24026621 --version-name '2026.12.2 #177rur' \
//     --sha256sums dist/SHA256SUMS.txt --output release-notes.md \
//     [--artifacts-file dist/artifacts.json] [--whats-new-file rustore-whatsnew.txt] \
//     [--download-url <url>] [--release-url <url>] [--run-url <url>] \
//     [--commit <sha>] [--repository owner/repo] [--server-url <url>]

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import {
  computeReleaseMeta,
  getVariants,
  isMainModule,
  loadConfig,
  optionalString,
  parseArgs,
  readJsonFile,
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

export function parseSha256Sums(content, fileName) {
  if (typeof fileName !== 'string' || fileName.trim() === '') {
    throw new Error('parseSha256Sums: не указано имя файла');
  }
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

function normalizeSha256(value, label) {
  const text = String(value ?? '').trim().toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(text)) {
    throw new Error(`${label}: SHA-256 должен быть 64 hex-символами`);
  }
  return text;
}

function normalizeSize(value, label) {
  const numeric = Number(value);
  if (!Number.isSafeInteger(numeric) || numeric <= 0) {
    throw new Error(`${label}: размер должен быть положительным целым числом байт`);
  }
  return numeric;
}

function normalizeWhatsNew(text) {
  return String(text ?? '')
    .replace(/^\uFEFF/, '')
    .replace(/\r\n?/g, '\n')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

/**
 * Loads artifact list ({tag, modPackage, accountSuffix, title, file, sha256, size}).
 * If --artifacts-file is given, reads it; otherwise builds it from config variants +
 * SHA256SUMS.txt + files in the same directory as SHA256SUMS.txt.
 */
export function loadArtifacts({ config, artifactsFile = '', sha256sumsPath, sha256sumsContent }) {
  const variants = getVariants(config);
  const variantByTag = new Map(variants.map((v) => [v.tag, v]));

  if (artifactsFile) {
    const raw = readJsonFile(artifactsFile, 'artifacts.json');
    const list = Array.isArray(raw) ? raw : (raw && Array.isArray(raw.artifacts) ? raw.artifacts : null);
    if (!list || list.length === 0) {
      throw new Error(`${artifactsFile}: нет списка artifacts`);
    }
    return list.map((entry, index) => {
      const label = `${artifactsFile}: artifacts[${index}]`;
      if (!entry || typeof entry !== 'object') {
        throw new Error(`${label} должен быть объектом`);
      }
      const variant = variantByTag.get(String(entry.tag ?? '').trim());
      const file = String(entry.file ?? variant?.outputApk ?? '').trim();
      if (!variant) throw new Error(`${label}: неизвестный вариант "${entry.tag}"`);
      if (!file) throw new Error(`${label}: не указан file`);
      return {
        tag: variant.tag,
        modPackage: String(entry.modPackage ?? variant.modPackage).trim(),
        accountSuffix: String(entry.accountSuffix ?? variant.accountSuffix).trim(),
        title: String(entry.title ?? variant.title).trim() || variant.tag,
        file,
        sha256: normalizeSha256(entry.sha256, label),
        size: normalizeSize(entry.size, label),
      };
    });
  }

  const distDir = dirname(resolve(sha256sumsPath));
  let sumsContent = sha256sumsContent;
  if (sumsContent === undefined) {
    try {
      sumsContent = readFileSync(sha256sumsPath, 'utf8');
    } catch (error) {
      throw new Error(`Не удалось прочитать ${sha256sumsPath}: ${error.message}`);
    }
  }
  return variants.map((variant) => {
    const file = variant.outputApk;
    const sha256 = parseSha256Sums(sumsContent, file);
    const filePath = join(distDir, file);
    let size = 0;
    if (existsSync(filePath) && statSync(filePath).isFile()) {
      size = statSync(filePath).size;
    }
    return {
      tag: variant.tag,
      modPackage: variant.modPackage,
      accountSuffix: variant.accountSuffix,
      title: variant.title,
      file,
      sha256,
      size,
    };
  });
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
  artifacts,
  whatsNew = '',
  downloadUrl = '',
  runUrl = '',
  commit = '',
  releaseUrl = '',
}) {
  const catalogUrl = `https://www.rustore.ru/catalog/app/${encodeURIComponent(config.upstreamPackage)}`;
  const upstreamAppLine =
    config.upstreamAppId === undefined || config.upstreamAppId === null
      ? ''
      : `, upstreamAppId ${inlineCode(config.upstreamAppId)}`;
  const changelog = normalizeWhatsNew(whatsNew);

  const lines = [
    `# Яндекс Музыка ${meta.versionName} — OriginOS Island mod (${meta.versionCode})`,
    '',
    'Неофициальная сборка Яндекс Музыки из RuStore, адаптированная под атомный плеер OriginPlayer',
    'и островок OriginOS. Мод обеспечивает только полную совместимость с плеером и островком',
    'OriginOS и **не даёт бесплатных подписок**, не обходит оплату и не взламывает приложение.',
    '',
    '## Сборка',
    '',
    `- Версия Яндекс Музыки (upstream): ${inlineCode(meta.versionName)} (versionCode ${inlineCode(meta.versionCode)}${upstreamAppLine})`,
    `- Версия мода: ${inlineCode(meta.modVersionName)}`,
    `- Исходный пакет: ${inlineCode(config.upstreamPackage)}`,
    `- Вариантов APK: ${artifacts.length}`,
    `- Релизный тег: ${inlineCode(meta.tag)}`,
    '',
    '## Что нового в Яндекс Музыке (RuStore)',
    '',
  ];

  if (changelog) {
    lines.push(changelog);
  } else {
    lines.push('RuStore не опубликовал список изменений для этой версии.');
  }

  lines.push(
    '',
    '## APK-варианты',
    '',
    'Собирается один и тот же мод под разные имена пакетов, чтобы OriginOS считала его совместимым',
    'плеером. Установите **только один** вариант — тот, чьё настоящее приложение-донор не установлено',
    'на телефоне (либо удалите донора перед установкой).',
    '',
  );

  for (const artifact of artifacts) {
    lines.push(
      `- **${artifact.title}** (${inlineCode(artifact.tag)}) — пакет ${inlineCode(artifact.modPackage)}`,
      `  - файл: ${inlineCode(artifact.file)}${artifact.size ? ` — ${formatBytes(artifact.size)}` : ''}`,
      `  - SHA-256: ${inlineCode(artifact.sha256)}`,
    );
  }

  lines.push(
    '',
    '## Что меняет мод',
    '',
    `- Переименовывает пакет (${inlineCode(config.upstreamPackage)} → один из пакетов выше) и подписывает dev-ключом проекта.`,
    '- Применяет smali-патчи проекта для полной интеграции с OriginPlayer/островком OriginOS: карточка и островок, обложка и метаданные, перемотка, play/pause, next/prev, repeat, лайк, синхронная лирика, списки `Playlist` / `Favorites list` / `Download list`.',
    '- Оригинальный функционал Яндекс Музыки из APK RuStore сохранён; бесплатные подписки и обход оплаты мод не добавляет.',
    '- Для каждого варианта собран универсальный APK (один файл для всех поддерживаемых ABI).',
    '',
    '## Установка',
    '',
    `1. Выберите один вариант из списка выше (обычно ${inlineCode('apple')} — ${inlineCode('com.apple.android.music')}).`,
    '2. Удалите настоящее приложение-донор с тем же пакетом (Apple Music, Spotify, Kuwo, Luna) или прежнюю версию мода, если она установлена с другой подписью: данные конфликтующего приложения могут быть потеряны. Оригинальную Яндекс Музыку можно не удалять.',
    '3. При необходимости разрешите установку приложений из неизвестных источников и установите APK. На vivo при установке может появиться системное окно подтверждения — разблокируйте телефон и закройте плавающую карточку плеера.',
    '4. Проверьте целостность файла по SHA-256 (см. ниже).',
    '',
    '## Источник',
    '',
    `- Страница приложения в RuStore: <${catalogUrl}>`,
  );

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
    '## Важно',
    '',
    '- Это неофициальная сборка сообщества. Она не связана с Яндексом, RuStore и vivo/iQOO.',
    '- Мод даёт только полную совместимость с плеером и островком OriginOS и **не даёт никаких бесплатных подписок**, не открывает платный контент и не взламывает приложение: платные возможности по-прежнему требуют подписку Яндекс Плюс в вашем аккаунте.',
    '- APK подписан ключом сборки проекта, а не ключом Яндекса. Если Android не даёт обновить мод поверх предыдущей версии, удалите старую версию (данные могут быть потеряны).',
    '- Работа интеграции с OriginOS Island зависит от устройства, версии OriginOS и прошивки.',
    '- Используйте сборку на свой риск и только в личных целях.',
    '',
    '## Проверка SHA-256',
    '',
    'Контрольные суммы всех APK лежат в ассете `SHA256SUMS.txt` рядом с релизом.',
    '',
    '- Linux/macOS: `sha256sum -c SHA256SUMS.txt`',
    '- Windows PowerShell: `Get-FileHash .\\<файл>.apk -Algorithm SHA256`',
    '',
    'Ожидаемые значения:',
    '',
  );

  for (const artifact of artifacts) {
    lines.push(`- ${inlineCode(artifact.file)}: ${inlineCode(artifact.sha256)}`);
  }
  lines.push('');

  return lines.join('\n');
}

function printUsage() {
  process.stdout.write(
    [
      'Usage: node scripts/release-notes.mjs --config config.json \\',
      "         --version-code <code> --version-name '<name>' \\",
      '         --sha256sums dist/SHA256SUMS.txt --output release-notes.md \\',
      '         [--artifacts-file dist/artifacts.json] [--whats-new-file rustore-whatsnew.txt] \\',
      '         [--download-url <url>] [--release-url <url>] \\',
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

  const artifacts = loadArtifacts({
    config,
    artifactsFile: optionalString(args, 'artifacts-file'),
    sha256sumsPath: sumsPath,
    sha256sumsContent: sumsContent,
  });

  let whatsNew = '';
  const whatsNewFile = optionalString(args, 'whats-new-file');
  if (whatsNewFile) {
    try {
      whatsNew = readFileSync(whatsNewFile, 'utf8');
    } catch (error) {
      if (error && error.code === 'ENOENT') {
        whatsNew = '';
      } else {
        throw new Error(`Не удалось прочитать ${whatsNewFile}: ${error.message}`);
      }
    }
  }

  const notes = renderReleaseNotes({
    config,
    meta,
    artifacts,
    whatsNew,
    downloadUrl: optionalString(args, 'download-url'),
    runUrl: optionalString(args, 'run-url') || defaultRunUrl(serverUrl),
    commit: optionalString(args, 'commit') || process.env.GITHUB_SHA || '',
    releaseUrl: optionalString(args, 'release-url') || meta.releaseUrl,
  });

  const outputAbsolute = resolve(outputPath);
  mkdirSync(dirname(outputAbsolute), { recursive: true });
  writeFileSync(outputAbsolute, notes.endsWith('\n') ? notes : `${notes}\n`, 'utf8');
  process.stdout.write(`release-notes: записан ${outputPath} (${meta.tag}, ${artifacts.length} APK)\n`);
}

if (isMainModule(import.meta.url)) {
  try {
    main();
  } catch (error) {
    console.error(`release-notes: ${error.message}`);
    process.exit(1);
  }
}
