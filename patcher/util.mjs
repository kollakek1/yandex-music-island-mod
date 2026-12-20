// util.mjs — shared helpers for the auto-patcher (cross-platform: Windows + Linux/macOS).

import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { spawnSync } from 'node:child_process';

export const IS_WIN = process.platform === 'win32';

export function exe(base) {
  return IS_WIN ? `${base}.exe` : base;
}

export function pathKey(p) {
  return IS_WIN ? p.toLowerCase() : p;
}

export function ensureDir(dir) {
  fs.mkdirSync(dir, { recursive: true });
  return dir;
}

export function rmrf(target) {
  fs.rmSync(target, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}

export function sha256File(file) {
  const hash = crypto.createHash('sha256');
  const fd = fs.openSync(file, 'r');
  try {
    const buf = Buffer.allocUnsafe(1024 * 1024);
    let n;
    while ((n = fs.readSync(fd, buf, 0, buf.length, null)) > 0) hash.update(buf.subarray(0, n));
  } finally {
    fs.closeSync(fd);
  }
  return hash.digest('hex');
}

export function formatBytes(n) {
  if (n == null || Number.isNaN(Number(n))) return '?';
  const v = Number(n);
  if (v < 1024) return `${v} B`;
  if (v < 1024 * 1024) return `${(v / 1024).toFixed(1)} KiB`;
  if (v < 1024 * 1024 * 1024) return `${(v / (1024 * 1024)).toFixed(1)} MiB`;
  return `${(v / (1024 * 1024 * 1024)).toFixed(2)} GiB`;
}

// ---------------------------------------------------------------- tool discovery

/** Find an executable on PATH (and optionally extra dirs), honoring PATHEXT on Windows. */
export function findOnPath(name, extraDirs = []) {
  if (name.includes('/') || name.includes('\\')) {
    return fs.existsSync(name) && fs.statSync(name).isFile() ? path.resolve(name) : null;
  }
  const dirs = [...extraDirs.filter(Boolean), ...(process.env.PATH || '').split(path.delimiter).filter(Boolean)];
  const exts = IS_WIN
    ? (process.env.PATHEXT || '.EXE;.CMD;.BAT;.COM').split(';').filter(Boolean).map((e) => e.toLowerCase())
    : [''];
  const candidates = IS_WIN
    ? (path.extname(name) ? [name] : exts.flatMap((e) => [name + e, name]))
    : [name];
  for (const dir of dirs) {
    for (const cand of candidates) {
      const full = path.join(dir, cand);
      try {
        if (fs.existsSync(full) && fs.statSync(full).isFile()) return full;
      } catch { /* ignore */ }
    }
  }
  return null;
}

/** Locate a JDK tool (java, javac) from PATH or JAVA_HOME. */
export function findJdkTool(name) {
  const binName = exe(name);
  const fromJdkHome = () => {
    for (const home of [process.env.JAVA_HOME, process.env.JDK_HOME]) {
      if (!home) continue;
      const cand = path.join(home, 'bin', binName);
      if (fs.existsSync(cand) && fs.statSync(cand).isFile()) return cand;
    }
    return null;
  };
  const fromPath = findOnPath(name);
  return fromJdkHome() || fromPath || null;
}

/** Locate the Android SDK root via env vars and common default locations. */
export function findAndroidSdk() {
  const home = os.homedir();
  const candidates = [
    process.env.ANDROID_HOME,
    process.env.ANDROID_SDK_ROOT,
    process.env.LOCALAPPDATA ? path.join(process.env.LOCALAPPDATA, 'Android', 'Sdk') : null,
    path.join(home, 'Android', 'Sdk'),
    path.join(home, 'Library', 'Android', 'sdk'),
    IS_WIN ? 'C:\\Android\\Sdk' : null,
  ].filter(Boolean);
  for (const c of candidates) {
    if (fs.existsSync(c) && fs.statSync(c).isDirectory()) return path.resolve(c);
  }
  return null;
}

function versionSortDesc(a, b) {
  const pa = a.split(/[^0-9A-Za-z]+/).filter(Boolean);
  const pb = b.split(/[^0-9A-Za-z]+/).filter(Boolean);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const x = pa[i] ?? '';
    const y = pb[i] ?? '';
    const nx = /^\d+$/.test(x) ? parseInt(x, 10) : NaN;
    const ny = /^\d+$/.test(y) ? parseInt(y, 10) : NaN;
    if (!Number.isNaN(nx) && !Number.isNaN(ny) && nx !== ny) return ny - nx;
    if (x !== y) return x < y ? 1 : -1;
  }
  return 0;
}

/**
 * Find a complete build-tools dir (35.0.0 preferred, else newest with d8.jar + apksigner.jar).
 * Returns { dir, d8Jar, apksignerJar, aapt2, zipalign }.
 */
export function findBuildTools(sdk) {
  const btRoot = path.join(sdk, 'build-tools');
  if (!fs.existsSync(btRoot)) return null;
  const dirs = fs.readdirSync(btRoot).filter((d) => {
    try { return fs.statSync(path.join(btRoot, d)).isDirectory(); } catch { return false; }
  });
  const ordered = dirs.includes('35.0.0') ? ['35.0.0', ...dirs.filter((d) => d !== '35.0.0').sort(versionSortDesc)] : dirs.sort(versionSortDesc);
  for (const d of ordered) {
    const dir = path.join(btRoot, d);
    const info = {
      version: d,
      dir,
      d8Jar: path.join(dir, 'lib', 'd8.jar'),
      apksignerJar: path.join(dir, 'lib', 'apksigner.jar'),
      aapt2: path.join(dir, exe('aapt2')),
      zipalign: path.join(dir, exe('zipalign')),
    };
    if (fs.existsSync(info.d8Jar) && fs.existsSync(info.apksignerJar) && fs.existsSync(info.aapt2) && fs.existsSync(info.zipalign)) return info;
  }
  return null;
}

/** Find android.jar (android-35 preferred, else newest platform). */
export function findAndroidJar(sdk) {
  const platRoot = path.join(sdk, 'platforms');
  if (!fs.existsSync(platRoot)) return null;
  const dirs = fs.readdirSync(platRoot).filter((d) => {
    try { return fs.statSync(path.join(platRoot, d)).isDirectory(); } catch { return false; }
  });
  const ordered = dirs.includes('android-35') ? ['android-35', ...dirs.filter((d) => d !== 'android-35').sort(versionSortDesc)] : dirs.sort(versionSortDesc);
  for (const d of ordered) {
    const jar = path.join(platRoot, d, 'android.jar');
    if (fs.existsSync(jar)) return { jar, platform: d };
  }
  return null;
}

// ---------------------------------------------------------------- process runner

/**
 * Run a command synchronously, capturing stdout+stderr. Throws on non-zero exit unless allowFailure.
 * @returns {{status:number, stdout:string, stderr:string, output:string, cmd:string}}
 */
export function run(cmd, args, opts = {}) {
  const { cwd, logFile, allowFailure = false, env, what = null, echo = false } = opts;
  const res = spawnSync(cmd, args, {
    cwd,
    env: env ? { ...process.env, ...env } : process.env,
    encoding: 'utf8',
    maxBuffer: 128 * 1024 * 1024,
    windowsHide: true,
  });
  const stdout = res.stdout ?? '';
  const stderr = res.stderr ?? '';
  const output = stdout + (stdout && stderr && !stdout.endsWith('\n') ? '\n' : '') + stderr;
  if (logFile) {
    try {
      ensureDir(path.dirname(logFile));
      fs.writeFileSync(logFile, `$ ${cmd} ${args.map(quoteArg).join(' ')}\n\n${output}`, 'utf8');
    } catch { /* logging must never fail the build */ }
  }
  if (echo && output.trim()) process.stdout.write(output.endsWith('\n') ? output : output + '\n');
  if (res.error) {
    if (allowFailure) return { status: -1, stdout, stderr, output: output + String(res.error), cmd };
    throw new Error(`${what || 'Command'} failed to start: ${cmd}: ${res.error.message}`);
  }
  if (res.status !== 0 && !allowFailure) {
    const tail = output.trim().split(/\r?\n/).slice(-25).join('\n');
    const err = new Error(`${what || 'Command'} failed (exit ${res.status}): ${path.basename(cmd)} ${args.slice(0, 4).join(' ')} ...\n${tail}`);
    err.status = res.status;
    err.output = output;
    throw err;
  }
  return { status: res.status ?? 0, stdout, stderr, output, cmd };
}

function quoteArg(a) {
  const s = String(a);
  return /[\s"']/.test(s) ? `"${s.replace(/"/g, '\\"')}"` : s;
}

export function tailLines(text, n = 25) {
  return String(text || '').trim().split(/\r?\n/).slice(-n).join('\n');
}
