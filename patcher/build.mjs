#!/usr/bin/env node
// build.mjs — self-contained, cross-platform auto-patcher for the Yandex Music OriginOS Island
// direct mod (RuStore universal APK in -> signed patched universal APK out).
//
// Usage:
//   node patcher/build.mjs --input <upstream.apk> --config <config.json> [--variant <tag>]
//                          [--output <out.apk>] [--work <dir>] [--keep-work] [--sha256-file <path>]
//
// --variant selects a package variant from config.json ("variants"; default: primary variant).
//
// Pipeline:
//   1. preflight (JDK, Android SDK build-tools 35.0.0, platforms/android-35, vendor assets, input identity)
//   2. apktool d -r (smali only) of the upstream universal APK
//   3. patch-smali.mjs (core ixm/twm/b14 + browse exm/qwm + legacy gates zwm/r4a/rs2; idempotent)
//   4. smali assemble -> classes.dex (smali), classes2.dex (smali_classes2), classes3.dex (smali_classes3)
//   5. javac helper+browse Java (Java 8, android.jar API 35) + smali assemble smali_classes8 + d8 -> classes8.dex
//   6. DirectModTool build-base: manifest patch (package, authorities, permissions, vivo action) + stage dexes
//   7. compat on the single APK: axml-replace -> arsc sync authority -> arsc account type -> dex sigcheck
//   8. zipalign -P 16 -f 4 + apksigner sign (v1+v2+v3, v4 off) via `java -jar build-tools/.../lib/apksigner.jar`
//   9. verify: apksigner (default + min-sdk 21), zipalign -c -P 16 4, aapt2 badging, DirectModTool verify
//  10. copy to --output, print size + SHA-256

import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { patchSmaliTree, PatchError } from './patch-smali.mjs';
import { readConfigFile, resolveVariants, findVariant } from './config.mjs';
import {
  findJdkTool,
  findAndroidSdk,
  findBuildTools,
  findAndroidJar,
  run,
  ensureDir,
  rmrf,
  sha256File,
  formatBytes,
  tailLines,
} from './util.mjs';

const __filename = fileURLToPath(import.meta.url);
const PATCHER_DIR = path.dirname(__filename);
const REPO_ROOT = path.resolve(PATCHER_DIR, '..');

const SERVICE_CLASS = 'com.yandex.music.shared.media.session.session.Media3LibraryService';
const ACTION_NAME = 'com.vivo.musicwidgetmix.support.service';
const KEYSTORE_ALIAS = 'direct-mod';
const KEYSTORE_PASS = 'directmod';

const TOTAL_STEPS = 10;

function usage() {
  console.log(`usage: node patcher/build.mjs --input <apk> --config <config.json> [--variant <tag>] [--output <apk>] [--work <dir>] [--keep-work] [--sha256-file <path>]

  --input <apk>         upstream RuStore universal APK (e.g. ru.yandex.music 2026.12.2 #177rur)
  --variant <tag>       package variant from config.variants (default: primary variant = variants[0])
  --output <apk>        output APK (default: dist/<variant.outputApk>, e.g. dist/YandexMusic-Island-apple-universal.apk)
  --config <json>       config file (default: config.json)
  --work <dir>          explicit working directory (kept after build)
  --keep-work           keep the auto-created temporary working directory
  --sha256-file <path>  write "<sha256>  <basename>" to this file`);
}

function parseArgs(argv) {
  const opts = { input: null, output: null, config: 'config.json', variant: null, work: null, keepWork: false, sha256File: null };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const next = () => {
      if (i + 1 >= argv.length) throw new Error(`missing value for ${a}`);
      return argv[++i];
    };
    switch (a) {
      case '--input': opts.input = next(); break;
      case '--output': opts.output = next(); break;
      case '--config': opts.config = next(); break;
      case '--variant': opts.variant = next(); break;
      case '--work': opts.work = next(); break;
      case '--keep-work': opts.keepWork = true; break;
      case '--sha256-file': opts.sha256File = next(); break;
      case '--help': case '-h': opts.help = true; break;
      default: throw new Error(`unknown argument: ${a}`);
    }
  }
  return opts;
}

function loadConfig(file, variantTag) {
  const raw = readConfigFile(file);
  const variants = resolveVariants(raw, file);
  const variant = variantTag ? findVariant(variants, variantTag) : variants[0];
  const cfg = {
    ...raw,
    modPackage: variant.modPackage,
    tag: variant.tag,
    accountSuffix: variant.accountSuffix,
    outputApk: variant.outputApk,
    title: variant.title,
  };
  if (cfg.serviceClass === undefined || cfg.serviceClass === null) cfg.serviceClass = SERVICE_CLASS;
  if (cfg.actionName === undefined || cfg.actionName === null) cfg.actionName = ACTION_NAME;
  return cfg;
}

function listZipNames(file) {
  const buf = fs.readFileSync(file);
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error(`ZIP EOCD not found: ${file}`);
  const count = buf.readUInt16LE(eocd + 10);
  const cdOffset = buf.readUInt32LE(eocd + 16);
  if (count === 0xffff || cdOffset === 0xffffffff) throw new Error(`ZIP64 archive is not supported: ${file}`);
  const names = [];
  let p = cdOffset;
  for (let i = 0; i < count; i++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error(`bad ZIP central directory entry at ${p} in ${file}`);
    const nl = buf.readUInt16LE(p + 28);
    const el = buf.readUInt16LE(p + 30);
    const cl = buf.readUInt16LE(p + 32);
    names.push(buf.toString('utf8', p + 46, p + 46 + nl));
    p += 46 + nl + el + cl;
  }
  return names;
}

function walkFiles(dir, ext) {
  const out = [];
  const rec = (d) => {
    for (const ent of fs.readdirSync(d, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
      const full = path.join(d, ent.name);
      if (ent.isDirectory()) rec(full);
      else if (ent.isFile() && ent.name.endsWith(ext)) out.push(full);
    }
  };
  rec(dir);
  return out;
}

function indentOutput(text, log, prefix = '  ') {
  for (const line of String(text).split(/\r?\n/)) {
    if (line.trim() !== '') log(prefix + line);
  }
}

async function main() {
  let opts;
  try { opts = parseArgs(process.argv.slice(2)); } catch (e) { console.error('ERROR: ' + e.message); usage(); process.exit(2); }
  if (opts.help) { usage(); return; }
  if (!opts.input) { console.error('ERROR: --input is required'); usage(); process.exit(2); }

  const inputAbs = path.resolve(opts.input);
  const configAbs = path.resolve(opts.config);
  let cfg;
  try {
    cfg = loadConfig(configAbs, opts.variant);
  } catch (e) {
    console.error('ERROR: ' + e.message);
    process.exit(2);
  }
  const outputAbs = path.resolve(opts.output || path.join('dist', cfg.outputApk || `YandexMusic-Island-${cfg.tag}-universal.apk`));
  const sha256FileAbs = opts.sha256File ? path.resolve(opts.sha256File) : null;

  const oldPkg = cfg.upstreamPackage;
  const newPkg = cfg.modPackage;
  const accountSuffix = cfg.accountSuffix;
  const serviceClass = cfg.serviceClass || SERVICE_CLASS;
  const actionName = cfg.actionName || ACTION_NAME;

  let stepNo = 0;
  const step = (title) => { stepNo++; console.log(`\n==> [${stepNo}/${TOTAL_STEPS}] ${title}`); };
  const log = (m) => console.log(m);

  const vendorDir = path.join(REPO_ROOT, 'vendor');
  const apktoolJar = path.join(vendorDir, 'apktool.jar');
  const smaliDir = path.join(vendorDir, 'smali');
  const srcDir = path.join(vendorDir, 'src');
  const compatDir = path.join(vendorDir, 'compat');
  const axmlTool = path.join(compatDir, 'axml-replace.mjs');
  const arscTool = path.join(compatDir, 'arsc-tool.mjs');
  const sigTool = path.join(compatDir, 'dex-sigcheck-patch.mjs');
  const directModJava = path.join(vendorDir, 'DirectModTool.java');
  const keystore = path.join(vendorDir, 'keystore', 'direct.jks');

  let createdTempWork = false;
  let workDir = null;
  let success = false;

  try {
    // ------------------------------------------------------------------ 1. preflight
    step('Preflight');
    if (!fs.existsSync(inputAbs)) throw new Error(`input APK not found: ${inputAbs}`);
    for (const f of [apktoolJar, path.join(smaliDir, 'smali.jar'), axmlTool, arscTool, sigTool, directModJava, keystore]) {
      if (!fs.existsSync(f)) throw new Error(`vendored asset missing: ${f} (expected under ${vendorDir})`);
    }
    if (!fs.existsSync(srcDir) || walkFiles(srcDir, '.java').length === 0) throw new Error(`vendored Java sources missing: ${srcDir}`);

    const java = findJdkTool('java');
    const javac = findJdkTool('javac');
    if (!java || !javac) throw new Error('JDK not found: need java and javac on PATH or in JAVA_HOME (JDK 21+ recommended)');
    const sdk = findAndroidSdk();
    if (!sdk) throw new Error('Android SDK not found: set ANDROID_HOME or ANDROID_SDK_ROOT (needs build-tools;35.0.0 and platforms;android-35)');
    const bt = findBuildTools(sdk);
    if (!bt) throw new Error(`Android SDK build-tools with d8.jar/apksigner.jar/aapt2/zipalign not found under ${path.join(sdk, 'build-tools')} (install build-tools;35.0.0)`);
    const android = findAndroidJar(sdk);
    if (!android) throw new Error(`android.jar not found under ${path.join(sdk, 'platforms')} (install platforms;android-35)`);
    const d8Jar = bt.d8Jar;
    const apksignerJar = bt.apksignerJar;
    const aapt2 = bt.aapt2;
    const zipalign = bt.zipalign;

    log(`  input          : ${inputAbs}`);
    log(`  output         : ${outputAbs}`);
    log(`  config         : ${configAbs} (upstream=${oldPkg} -> mod=${newPkg}, tag=${cfg.tag}, title=${JSON.stringify(cfg.title)}, accountSuffix=${JSON.stringify(accountSuffix)})`);
    log(`  java           : ${java}`);
    log(`  javac          : ${javac}`);
    log(`  android sdk    : ${sdk}`);
    log(`  build-tools    : ${bt.version} (${bt.dir})`);
    log(`  android.jar    : ${android.jar} (${android.platform})`);

    const inputSize = fs.statSync(inputAbs).size;
    const inputSha = sha256File(inputAbs);
    const pre = run(aapt2, ['dump', 'badging', inputAbs], { what: 'aapt2 dump badging (input)' });
    const firstLine = pre.stdout.split(/\r?\n/).find((l) => l.startsWith('package:')) || '';
    const bm = /^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'/.exec(firstLine);
    if (!bm) throw new Error(`cannot parse aapt2 badging of input APK: ${firstLine.slice(0, 160)}`);
    const inPkg = bm[1], inVc = bm[2], inVn = bm[3];
    log(`  input identity : package=${inPkg} versionCode=${inVc} versionName="${inVn}" size=${inputSize} (${formatBytes(inputSize)}) sha256=${inputSha}`);
    if (/\bsplit='/.test(firstLine)) {
      throw new Error(`input APK is a split APK (${firstLine.slice(0, 200)}); build.mjs expects the single universal APK from RuStore`);
    }
    if (inPkg !== oldPkg) {
      throw new Error(`input package "${inPkg}" does not match config.upstreamPackage "${oldPkg}"; refusing to patch the wrong APK`);
    }
    const zipNames = listZipNames(inputAbs);
    for (const required of ['AndroidManifest.xml', 'resources.arsc', 'classes.dex']) {
      if (!zipNames.includes(required)) throw new Error(`input APK is missing ${required}; not a valid universal base APK`);
    }
    const dexNums = new Set();
    for (const n of zipNames) {
      const dm = /^classes(\d*)\.dex$/.exec(n);
      if (dm) dexNums.add(dm[1] === '' ? 1 : parseInt(dm[1], 10));
    }
    const maxDex = Math.max(...dexNums);
    const newDexIndex = Math.max(maxDex + 1, 4);
    const newDexName = newDexIndex === 1 ? 'classes.dex' : `classes${newDexIndex}.dex`;
    log(`  input dexes    : ${[...dexNums].sort((a, b) => a - b).map((n) => (n === 1 ? 'classes.dex' : `classes${n}.dex`)).join(', ')} -> new combined dex will be ${newDexName}`);

    // working dir
    if (opts.work) {
      workDir = path.resolve(opts.work);
      ensureDir(workDir);
      log(`  work dir       : ${workDir} (explicit, kept)`);
    } else {
      workDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ym-island-build-'));
      createdTempWork = true;
      log(`  work dir       : ${workDir} (temporary${opts.keepWork ? ', kept' : ''})`);
    }
    const logsDir = ensureDir(path.join(workDir, 'logs'));
    const decDir = path.join(workDir, 'apktool');
    const stageDir = path.join(workDir, 'stage');
    const helperClassesDir = path.join(workDir, 'helper-classes');
    const toolClassesDir = path.join(workDir, 'tool-classes');
    const dex8Dir = path.join(workDir, 'dex8');
    for (const d of [decDir, stageDir, helperClassesDir, toolClassesDir, dex8Dir]) rmrf(d);
    ensureDir(stageDir);

    const smaliJars = fs.readdirSync(smaliDir).filter((f) => f.endsWith('.jar')).sort().map((f) => path.join(smaliDir, f)).join(path.delimiter);

    // ------------------------------------------------------------------ 2. decompile
    step('Decompile upstream APK with apktool (smali only)');
    run(java, ['-Xmx4g', '-jar', apktoolJar, 'd', '-r', '-f', '-o', decDir, inputAbs], {
      what: 'apktool decode',
      logFile: path.join(logsDir, '01-apktool-decode.log'),
    });
    for (const d of ['smali', 'smali_classes2', 'smali_classes3']) {
      if (!fs.existsSync(path.join(decDir, d))) throw new Error(`apktool output missing ${d}/ in ${decDir}`);
    }
    log(`  decompiled to ${decDir}`);

    // ------------------------------------------------------------------ 3. patch smali
    step('Patch smali (core ixm/twm/b14 + browse exm/qwm + legacy gates zwm/r4a/rs2)');
    let patchReport;
    try {
      patchReport = patchSmaliTree(decDir, { log: (m) => log('  ' + m) });
    } catch (err) {
      if (err instanceof PatchError) {
        throw new Error(`smali patch failed: ${err.message}\n  The upstream build (${inVn}, versionCode ${inVc}) likely differs from the version this patcher was written for. Update anchors/templates in patcher/patch-smali.mjs.`);
      }
      throw err;
    }
    log(`  patches applied: ${patchReport.changed} change(s)`);

    // ------------------------------------------------------------------ 4. assemble classes.dex .. classes3.dex
    step('Assemble classes.dex (smali), classes2.dex (smali_classes2), classes3.dex (smali_classes3)');
    if (fs.existsSync(path.join(decDir, 'smali_classes2', 'twm.smali'))) throw new Error('smali_classes2/twm.smali was not relocated to smali_classes8 (classes2 method limit!)');
    if (fs.existsSync(path.join(decDir, 'smali_classes3', 'b14.smali'))) throw new Error('smali_classes3/b14.smali was not relocated to smali_classes8 (classes3 method limit!)');
    const dexPlan = [
      { src: 'smali', out: 'classes.dex' },
      { src: 'smali_classes2', out: 'classes2.dex' },
      { src: 'smali_classes3', out: 'classes3.dex' },
    ];
    for (const p of dexPlan) {
      const srcPath = path.join(decDir, p.src);
      const outPath = path.join(stageDir, p.out);
      run(java, ['-Xmx2g', '-cp', smaliJars, 'com.android.tools.smali.smali.Main', 'assemble', '-a', '28', '-j', '4', '-o', outPath, srcPath], {
        what: `smali assemble ${p.src}`,
        logFile: path.join(logsDir, `02-smali-${p.out}.log`),
      });
      if (!fs.existsSync(outPath)) throw new Error(`smali assemble did not produce ${outPath}`);
      log(`  ${p.out} <- ${p.src}/ : ${fs.statSync(outPath).size} bytes`);
    }

    // ------------------------------------------------------------------ 5. helper+browse Java + moved smali -> classes8.dex
    step(`Compile helper+browse Java and build combined ${newDexName} (moved smali + Java via d8)`);
    const javaFiles = walkFiles(srcDir, '.java');
    run(javac, [
      '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options',
      '-classpath', android.jar, '-d', helperClassesDir, ...javaFiles,
    ], { what: 'javac helper+browse', logFile: path.join(logsDir, '03-javac-helper.log') });
    const classFiles = walkFiles(helperClassesDir, '.class');
    if (classFiles.length === 0) throw new Error('javac produced no .class files');
    log(`  javac: ${javaFiles.length} sources -> ${classFiles.length} classes`);

    const movedDir = path.join(decDir, 'smali_classes8');
    for (const f of ['twm.smali', 'b14.smali']) {
      if (!fs.existsSync(path.join(movedDir, f))) throw new Error(`missing relocated smali: ${path.join(movedDir, f)}`);
    }
    const movedDex = path.join(workDir, 'moved-smali.dex');
    rmrf(movedDex);
    run(java, ['-Xmx2g', '-cp', smaliJars, 'com.android.tools.smali.smali.Main', 'assemble', '-a', '28', '-j', '4', '-o', movedDex, movedDir], {
      what: 'smali assemble smali_classes8 (moved)',
      logFile: path.join(logsDir, '04-smali-moved.log'),
    });
    log(`  moved smali (smali_classes8) -> moved-smali.dex: ${fs.statSync(movedDex).size} bytes`);

    rmrf(dex8Dir); ensureDir(dex8Dir);
    run(java, ['-Xmx2g', '-cp', d8Jar, 'com.android.tools.r8.D8', '--min-api', '32', '--lib', android.jar, '--output', dex8Dir, movedDex, ...classFiles], {
      what: 'd8 helper+moved',
      logFile: path.join(logsDir, '05-d8-classes8.log'),
    });
    const dex8Outs = fs.readdirSync(dex8Dir).filter((f) => f.endsWith('.dex')).sort();
    if (dex8Outs.length > 1) {
      throw new Error(`d8 produced multiple dex files (${dex8Outs.join(', ')}): combined helper+moved dex exceeds one dex. Reduce inputs or split dexes.`);
    }
    if (dex8Outs.length !== 1 || !fs.existsSync(path.join(dex8Dir, 'classes.dex'))) throw new Error(`d8 did not produce a single classes.dex in ${dex8Dir}`);
    const newDexPath = path.join(stageDir, newDexName);
    fs.copyFileSync(path.join(dex8Dir, 'classes.dex'), newDexPath);
    log(`  ${newDexName} <- helper classes + moved smali : ${fs.statSync(newDexPath).size} bytes, sha256=${sha256File(newDexPath)}`);

    // ------------------------------------------------------------------ 6. DirectModTool build-base
    step('Patch manifest + stage dexes via DirectModTool build-base');
    run(javac, ['-encoding', 'UTF-8', '-d', toolClassesDir, directModJava], { what: 'javac DirectModTool', logFile: path.join(logsDir, '06-javac-directmodtool.log') });
    const baseRaw = path.join(workDir, 'base-raw.apk');
    rmrf(baseRaw);
    const dm = run(java, ['-Xmx1g', '-cp', toolClassesDir, 'DirectModTool', 'build-base', inputAbs, baseRaw, oldPkg, newPkg, serviceClass, actionName, stageDir], {
      what: 'DirectModTool build-base',
      logFile: path.join(logsDir, '06-directmod-build-base.log'),
    });
    indentOutput(dm.output, log);
    if (!fs.existsSync(baseRaw)) throw new Error(`DirectModTool did not write ${baseRaw}`);
    log(`  base raw APK: ${baseRaw} (${fs.statSync(baseRaw).size} bytes)`);

    // ------------------------------------------------------------------ 7. compat chain
    step('Compat edits: AXML strings -> ARSC sync authority -> ARSC account type -> Passport sigcheck');
    const compat1 = path.join(workDir, 'compat-01-axml.apk');
    const compat2 = path.join(workDir, 'compat-02-arsc-sync.apk');
    const compat3 = path.join(workDir, 'compat-03-arsc-account.apk');
    const compatOut = path.join(workDir, 'compat-04-final.apk');
    for (const f of [compat1, compat2, compat3, compatOut]) rmrf(f);

    const r1 = run(process.execPath, [
      axmlTool, 'patch', baseRaw, compat1,
      '--replace', `${oldPkg}.passport=>${newPkg}.passport`,
      '--replace', `/magic-link/${oldPkg}/finish=>/magic-link/${newPkg}/finish`,
      '--replace', `Accounts: ${oldPkg}=>Accounts: ${newPkg}`,
      '--replace', `LoginSDK: ${oldPkg}=>LoginSDK: ${newPkg}`,
      '--replace', `SSO: ${oldPkg}=>SSO: ${newPkg}`,
    ], { what: 'axml-replace', logFile: path.join(logsDir, '07-axml-replace.log') });
    indentOutput(r1.output, log);

    const r2 = run(process.execPath, [
      arscTool, 'patch', compat1, compat2,
      '--pkg', newPkg,
      '--replace', `com.yandex.passport.sync.${oldPkg}=>com.yandex.passport.sync.${newPkg}`,
    ], { what: 'arsc-tool (sync authority + package)', logFile: path.join(logsDir, '07-arsc-1-sync.log') });
    indentOutput(r2.output, log);

    let beforeSig = compat2;
    if (accountSuffix) {
      const r3 = run(process.execPath, [
        arscTool, 'patch', compat2, compat3,
        '--pkg', newPkg,
        '--replace', `com.yandex.passport=>com.yandex.passport.wl.${accountSuffix}`,
      ], { what: 'arsc-tool (account type)', logFile: path.join(logsDir, '07-arsc-2-account.log') });
      indentOutput(r3.output, log);
      beforeSig = compat3;
    } else {
      log('  accountSuffix is empty: skipping account type replacement');
    }

    const r4 = run(process.execPath, [sigTool, beforeSig, compatOut], {
      what: 'dex-sigcheck-patch',
      logFile: path.join(logsDir, '07-dex-sigcheck.log'),
    });
    indentOutput(r4.output, log);

    // ------------------------------------------------------------------ 8. zipalign + apksigner
    step('zipalign -P 16 -f 4 and apksigner sign (v1+v2+v3, v4 off)');
    const aligned = path.join(workDir, 'base-aligned.apk');
    const signed = path.join(workDir, 'signed.apk');
    rmrf(aligned); rmrf(signed);
    run(zipalign, ['-P', '16', '-f', '4', compatOut, aligned], {
      what: 'zipalign',
      logFile: path.join(logsDir, '08-zipalign.log'),
    });
    run(java, [
      '-jar', apksignerJar, 'sign',
      '--ks', keystore, '--ks-type', 'JKS', '--ks-key-alias', KEYSTORE_ALIAS,
      '--ks-pass', `pass:${KEYSTORE_PASS}`, '--key-pass', `pass:${KEYSTORE_PASS}`,
      '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true', '--v4-signing-enabled', 'false',
      '--out', signed, aligned,
    ], { what: 'apksigner sign', logFile: path.join(logsDir, '08-apksigner-sign.log') });
    if (!fs.existsSync(signed)) throw new Error('apksigner did not produce signed APK');
    log(`  aligned + signed: ${signed} (${fs.statSync(signed).size} bytes)`);

    // ------------------------------------------------------------------ 9. verify
    step('Verify: apksigner, zipalign, aapt2 badging, DirectModTool verify');
    const vDefault = run(java, ['-jar', apksignerJar, 'verify', '--verbose', '--print-certs', signed], {
      what: 'apksigner verify',
      logFile: path.join(logsDir, '09-apksigner-verify.log'),
    });
    const v21 = run(java, ['-jar', apksignerJar, 'verify', '--verbose', '--min-sdk-version', '21', signed], {
      what: 'apksigner verify --min-sdk-version 21',
      logFile: path.join(logsDir, '09-apksigner-verify-minsdk21.log'),
    });
    if (!/^Verifies\s*$/m.test(vDefault.output)) throw new Error('apksigner verify (default) did not report "Verifies"');
    for (const needle of [
      'Verified using v1 scheme (JAR signing): true',
      'Verified using v2 scheme (APK Signature Scheme v2): true',
      'Verified using v3 scheme (APK Signature Scheme v3): true',
    ]) {
      if (!v21.output.includes(needle)) throw new Error(`apksigner verify (minSdk 21) missing "${needle}"`);
    }
    const certMatch = /Signer #1 certificate SHA-256 digest: ([0-9a-f]+)/.exec(vDefault.output);
    const dnMatch = /Signer #1 certificate DN: (.+)/.exec(vDefault.output);
    log('  apksigner: Verifies; v1=true v2=true v3=true v4=false');
    if (dnMatch) log(`  signer DN: ${dnMatch[1].trim()}`);
    if (certMatch) log(`  signer certificate SHA-256: ${certMatch[1]}`);

    run(zipalign, ['-c', '-P', '16', '4', signed], {
      what: 'zipalign -c -P 16 4 (verify)',
      logFile: path.join(logsDir, '09-zipalign-check.log'),
    });
    log('  zipalign -c -P 16 4: OK (16 KiB page-aligned, 4-byte aligned)');

    const badge = run(aapt2, ['dump', 'badging', signed], { what: 'aapt2 dump badging (output)' });
    const outFirst = badge.stdout.split(/\r?\n/).find((l) => l.startsWith('package:')) || '';
    const om = /^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'/.exec(outFirst);
    if (!om) throw new Error(`cannot parse aapt2 badging of output APK: ${outFirst.slice(0, 160)}`);
    if (om[1] !== newPkg) throw new Error(`output package is "${om[1]}", expected "${newPkg}"`);
    log(`  aapt2 badging: ${outFirst}`);

    const tree = run(aapt2, ['dump', 'xmltree', signed, '--file', 'AndroidManifest.xml'], { what: 'aapt2 dump xmltree (output)' });
    if (!tree.stdout.includes(actionName)) throw new Error(`vivo action "${actionName}" missing in output manifest`);
    if (!tree.stdout.includes(serviceClass)) throw new Error(`target service "${serviceClass}" missing in output manifest`);
    log(`  vivo action present in ${serviceClass}`);

    const dVerify = run(java, ['-cp', toolClassesDir, 'DirectModTool', 'verify', signed, newPkg, serviceClass, actionName], {
      what: 'DirectModTool verify',
      logFile: path.join(logsDir, '09-directmod-verify.log'),
    });
    const dLines = dVerify.output.trim().split(/\r?\n/);
    log(`  DirectModTool verify: ${dLines[dLines.length - 1]}`);

    // ------------------------------------------------------------------ 10. finalize
    step('Finalize output');
    ensureDir(path.dirname(outputAbs));
    rmrf(outputAbs);
    fs.copyFileSync(signed, outputAbs);
    const outSize = fs.statSync(outputAbs).size;
    const outSha = sha256File(outputAbs);
    if (sha256FileAbs) {
      ensureDir(path.dirname(sha256FileAbs));
      fs.writeFileSync(sha256FileAbs, `${outSha}  ${path.basename(outputAbs)}\n`, 'utf8');
      log(`  wrote ${sha256FileAbs}`);
    }
    const summary = {
      output: outputAbs,
      size: outSize,
      sha256: outSha,
      package: newPkg,
      upstream_package: oldPkg,
      upstream_version_code: inVc,
      upstream_version_name: inVn,
      tag: cfg.tag,
      account_suffix: accountSuffix,
      new_dex: newDexName,
      apksigner: { v1: true, v2: true, v3: true, v4: false, signer_sha256: certMatch ? certMatch[1] : null },
      zipalign: { verified: true, page_size_kib: 16 },
      smali_patches_changed: patchReport.changed,
    };
    log(`  output : ${outputAbs}`);
    log(`  size   : ${outSize} bytes (${formatBytes(outSize)})`);
    log(`  sha256 : ${outSha}`);
    console.log('\nBUILD OK');
    console.log(JSON.stringify(summary));
    success = true;
  } catch (err) {
    console.error('\nERROR: ' + (err && err.message ? err.message : String(err)));
    if (workDir && fs.existsSync(workDir)) console.error(`Work dir kept for diagnosis: ${workDir}`);
    process.exitCode = 1;
  } finally {
    if (workDir && success && createdTempWork && !opts.keepWork) {
      try { rmrf(workDir); } catch { /* best effort */ }
    }
  }
}

main().catch((err) => {
  console.error('ERROR: ' + (err && err.stack ? err.stack : String(err)));
  process.exit(1);
});
