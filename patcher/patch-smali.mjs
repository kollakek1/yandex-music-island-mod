#!/usr/bin/env node
// patch-smali.mjs — cross-platform, idempotent Node port of the three PowerShell patch scripts
// used by the Yandex Music OriginOS Island direct mod:
//   1. helper/apply-core-patches.ps1   (ixm, twm, b14 -> smali_classes8, zom, t2n, e4f UI hook)
//   2. browse/apply-browse-patches.ps1 (exm.H, exm.J, qwm.b, qwm.e, qwm.c)
//   3. browse/apply-legacy-gates.ps1   (zwm.e x2, r4a.run x2, rs2.run)
//
// The port is line-for-line faithful (same anchors, same error conditions, same newline
// handling, same inserted text), so for the same apktool output it produces byte-identical
// smali files (see README "Patch parity").
//
// Usage (library):
//   import { patchSmaliTree } from './patch-smali.mjs';
//   const report = patchSmaliTree(apktoolDir, { core: true, browse: true, legacyGates: true });
//
// Usage (CLI):
//   node patch-smali.mjs <apktool-dir> [--only core|browse|gates]... [--json]
//
// Root layout expected (apktool d output):
//   <root>/smali/ixm.smali
//   <root>/smali_classes2/{twm,exm,qwm,zwm,r4a,rs2}.smali
//   <root>/smali_classes3/b14.smali
//   <root>/smali_classes8/{twm,b14}.smali   (created by relocation)

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export class PatchError extends Error {}

// ---------------------------------------------------------------- text helpers (PS parity)

function readUtf8(filePath) {
  // StreamReader(path, UTF8, detectEncodingFromByteOrderMarks=true) parity: strip BOM if present.
  let text = fs.readFileSync(filePath, 'utf8');
  if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
  return text;
}

function splitTextLines(text) {
  const nl = text.includes('\r\n') ? '\r\n' : '\n';
  return { lines: text.split(/\r?\n/), nl };
}

function saveTextLines(filePath, lines, nl) {
  fs.writeFileSync(filePath, lines.join(nl), { encoding: 'utf8' });
}

// ---------------------------------------------------------------- 1. core (apply-core-patches.ps1)

// 6) Settings/About UI hook: call IslandSettingsUi.onFragmentStart(this) at the start of
// e4f.onStart()V. e4f is the shared base fragment for Compose screens; the helper reacts only
// to b200 (Settings screen) and h5 (About screen). Uses existing p0, no register/locals changes.
function patchSettingsUi(root, log) {
  const e4fPath = path.join(root, 'smali', 'e4f.smali');
  if (!fs.existsSync(e4fPath)) {
    throw new PatchError(`Required smali file not found: ${e4fPath}`);
  }
  const { lines, nl } = splitTextLines(readUtf8(e4fPath));
  let methodStart = -1;
  for (let i = 0; i < lines.length; i++) {
    if (/^\.method\s+public\s+onStart\(\)V$/.test(lines[i].trim())) { methodStart = i; break; }
  }
  if (methodStart < 0) {
    throw new PatchError('e4f.smali: method public onStart()V not found (expected non-final public onStart()V)');
  }
  let methodEnd = -1;
  for (let i = methodStart + 1; i < lines.length; i++) {
    if (lines[i].trim() === '.end method') { methodEnd = i; break; }
  }
  if (methodEnd < 0) throw new PatchError('e4f.smali: .end method for onStart()V not found');

  const CALL = 'Lcom/kolla/ymisland/IslandSettingsUi;->onFragmentStart';
  for (let i = methodStart; i < methodEnd; i++) {
    if (lines[i].includes(CALL)) {
      log('e4f.smali: already patched (Settings/About UI hook)');
      return 0;
    }
  }

  const superLine = 'invoke-super {p0}, Landroidx/fragment/app/Fragment;->onStart()V';
  const superIdx = [];
  for (let i = methodStart + 1; i < methodEnd; i++) {
    if (lines[i].trim() === superLine) superIdx.push(i);
  }
  if (superIdx.length !== 1) {
    throw new PatchError(`e4f.smali: expected exactly one '${superLine}' in onStart()V, found ${superIdx.length}`);
  }
  const at = superIdx[0];

  // Sanity: onStart()V takes no parameters, so p0 is `this` and needs no new locals.
  let localsOk = false;
  for (let i = methodStart + 1; i < at; i++) {
    const t = lines[i].trim();
    if (/^\.locals\s+\d+$/.test(t) || /^\.registers\s+\d+$/.test(t)) { localsOk = true; break; }
    if (t !== '' && !t.startsWith('.') && !t.startsWith('#')) break;
  }
  if (!localsOk) {
    throw new PatchError('e4f.smali: .locals/.registers directive not found before invoke-super in onStart()V');
  }

  const m = /^(\s*)/.exec(lines[at]);
  const indent = m && m[1] ? m[1] : '    ';
  const inject = [
    indent + '# island: settings/about mod UI hook',
    indent + 'invoke-static {p0}, Lcom/kolla/ymisland/IslandSettingsUi;->onFragmentStart(Ljava/lang/Object;)V',
  ];
  lines.splice(at + 1, 0, ...inject);
  saveTextLines(e4fPath, lines, nl);
  log(`e4f.smali: PATCHED (IslandSettingsUi.onFragmentStart inserted after invoke-super at line ${at + 2})`);
  return 1;
}

function patchCore(root, log) {
  const ixmPath = path.join(root, 'smali', 'ixm.smali');
  const twmOrig = path.join(root, 'smali_classes2', 'twm.smali');
  const b14Orig = path.join(root, 'smali_classes3', 'b14.smali');
  const relocDir = path.join(root, 'smali_classes8');
  const twmReloc = path.join(relocDir, 'twm.smali');
  const b14Reloc = path.join(relocDir, 'b14.smali');

  if (!fs.existsSync(ixmPath)) throw new PatchError(`Required smali file not found: ${ixmPath}`);
  if (!fs.existsSync(twmOrig) && !fs.existsSync(twmReloc)) {
    throw new PatchError('twm.smali not found in smali_classes2 or smali_classes8');
  }
  if (!fs.existsSync(b14Orig) && !fs.existsSync(b14Reloc)) {
    throw new PatchError('b14.smali not found in smali_classes3 or smali_classes8');
  }

  let changedCount = 0;

  // ---- 1. smali/ixm.smali: IslandPatch.onBuildMetadata(p1) after .locals in <init>(Lhxm;)V
  {
    const { lines, nl } = splitTextLines(readUtf8(ixmPath));
    let methodStart = -1;
    for (let i = 0; i < lines.length; i++) {
      if (/^\.method\s+(public\s+)?constructor\s+<init>\(Lhxm;\)V$/.test(lines[i].trim())) { methodStart = i; break; }
    }
    if (methodStart < 0) throw new PatchError('ixm.smali: method <init>(Lhxm;)V not found');
    let methodEnd = -1;
    for (let i = methodStart + 1; i < lines.length; i++) {
      if (lines[i].trim() === '.end method') { methodEnd = i; break; }
    }
    if (methodEnd < 0) throw new PatchError('ixm.smali: .end method for <init>(Lhxm;)V not found');
    let already = false;
    for (let i = methodStart; i < methodEnd; i++) {
      if (lines[i].includes('Lcom/kolla/ymisland/IslandPatch;->onBuildMetadata')) { already = true; break; }
    }
    if (already) {
      log('ixm.smali: already patched (skip)');
    } else {
      let localsIdx = -1;
      for (let i = methodStart + 1; i < methodEnd; i++) {
        const t = lines[i].trim();
        if (/^\.locals\s+\d+$/.test(t)) { localsIdx = i; break; }
        if (/^\.registers\s+\d+$/.test(t)) {
          throw new PatchError('ixm.smali: method uses .registers instead of .locals; refusing to patch blindly');
        }
      }
      if (localsIdx < 0) throw new PatchError('ixm.smali: .locals directive not found in <init>(Lhxm;)V');
      lines.splice(localsIdx + 1, 0, '    invoke-static {p1}, Lcom/kolla/ymisland/IslandPatch;->onBuildMetadata(Ljava/lang/Object;)V');
      saveTextLines(ixmPath, lines, nl);
      log(`ixm.smali: PATCHED (onBuildMetadata inserted after .locals at line ${localsIdx + 2})`);
      changedCount++;
    }
  }

  // ---- 2. twm.smali: IslandPatch.onSessionCreated(p0) before return-void in constructor, relocate to smali_classes8
  {
    const twmPath = fs.existsSync(twmOrig) ? twmOrig : twmReloc;
    const { lines, nl } = splitTextLines(readUtf8(twmPath));
    let methodStart = -1;
    for (let i = 0; i < lines.length; i++) {
      if (/^\.method\s+(public\s+)?constructor\s+<init>\(/.test(lines[i].trim())) { methodStart = i; break; }
    }
    if (methodStart < 0) throw new PatchError('twm.smali: constructor <init>(...)V not found');
    let methodEnd = -1;
    for (let i = methodStart + 1; i < lines.length; i++) {
      if (lines[i].trim() === '.end method') { methodEnd = i; break; }
    }
    if (methodEnd < 0) throw new PatchError('twm.smali: .end method for constructor not found');
    let already = false;
    const returns = [];
    for (let i = methodStart; i < methodEnd; i++) {
      const t = lines[i].trim();
      if (t.includes('Lcom/kolla/ymisland/IslandPatch;->onSessionCreated')) already = true;
      if (t === 'return-void') returns.push(i);
    }
    if (already) {
      log('twm.smali: already patched');
    } else {
      if (returns.length !== 1) {
        throw new PatchError(`twm.smali: expected exactly one return-void in constructor, found ${returns.length}`);
      }
      const retIdx = returns[0];
      lines.splice(retIdx, 0, '    invoke-static {p0}, Lcom/kolla/ymisland/IslandPatch;->onSessionCreated(Ljava/lang/Object;)V');
      saveTextLines(twmPath, lines, nl);
      log(`twm.smali: PATCHED (onSessionCreated inserted before return-void at line ${retIdx + 1})`);
      changedCount++;
    }
    if (twmPath === twmOrig) {
      fs.mkdirSync(relocDir, { recursive: true });
      moveOverwrite(twmOrig, twmReloc);
      log('twm.smali: relocated smali_classes2/twm.smali -> smali_classes8/twm.smali (frees method_ids in classes2)');
      changedCount++;
    } else {
      log('twm.smali: already relocated in smali_classes8/twm.smali');
    }
  }

  // ---- 3. b14.smali: IslandPatch.onAuthHeader(v1) before OAuth "Authorization" header, relocate to smali_classes8
  {
    const b14Path = fs.existsSync(b14Orig) ? b14Orig : b14Reloc;
    const { lines, nl } = splitTextLines(readUtf8(b14Path));
    const anchors = [];
    for (let i = 0; i < lines.length; i++) {
      if (/^const-string\s+v2,\s*"Authorization"$/.test(lines[i].trim())) anchors.push(i);
    }
    if (anchors.length < 1) throw new PatchError('b14.smali: anchor const-string v2, "Authorization" not found');
    let insertedAny = false;
    let alreadyAny = false;
    for (let a = anchors.length - 1; a >= 0; a--) {
      const idx = anchors[a];
      let hasNew = false, hasInit = false, hasOauth = false, alreadyHere = false;
      const lo = Math.max(0, idx - 40);
      for (let j = lo; j < idx; j++) {
        const t = lines[j].trim();
        if (t.includes('Lcom/kolla/ymisland/IslandPatch;->onAuthHeader')) { alreadyHere = true; break; }
        if (t === 'new-instance v11, Ljen;') hasNew = true;
        if (t.includes('invoke-direct {v11}, Ljava/lang/Object;-><init>()V')) hasInit = true;
      }
      const lo2 = Math.max(0, idx - 140);
      for (let j = lo2; j < idx; j++) {
        if (/^const-string\s+v3,\s*"OAuth "$/.test(lines[j].trim())) { hasOauth = true; break; }
      }
      if (alreadyHere) { alreadyAny = true; continue; }
      if (!(hasNew && hasInit && hasOauth)) {
        throw new PatchError(`b14.smali: anchor at line ${idx + 1} does not look like the OAuth Authorization block (new=${hasNew}, init=${hasInit}, oauth=${hasOauth}); refusing to patch`);
      }
      lines.splice(idx, 0, '    invoke-static {v1}, Lcom/kolla/ymisland/IslandPatch;->onAuthHeader(Ljava/lang/String;)V');
      insertedAny = true;
    }
    if (insertedAny) {
      saveTextLines(b14Path, lines, nl);
      log('b14.smali: PATCHED (onAuthHeader inserted before Authorization header)');
      changedCount++;
    } else if (alreadyAny) {
      log('b14.smali: already patched');
    } else {
      throw new PatchError('b14.smali: nothing patched');
    }
    if (b14Path === b14Orig) {
      fs.mkdirSync(relocDir, { recursive: true });
      moveOverwrite(b14Orig, b14Reloc);
      log('b14.smali: relocated smali_classes3/b14.smali -> smali_classes8/b14.smali (frees method_ids in classes3)');
      changedCount++;
    } else {
      log('b14.smali: already relocated in smali_classes8/b14.smali');
    }
  }

  // ---- 4. smali/zom.smali: always advertise COMMAND_SET_REPEAT_MODE (15) in availablePlayerCommands
  // RuStore/Yandex hides repeat for non-local queues (e.g. Ynison/wave/playlist queues), so OriginPlayer
  // repeat button does nothing. Force command 15 to stay enabled in yom.e.
  {
    const zomPath = path.join(root, 'smali', 'zom.smali');
    if (!fs.existsSync(zomPath)) throw new PatchError(`Required smali file not found: ${zomPath}`);
    const { lines, nl } = splitTextLines(readUtf8(zomPath));
    const marker = '# island: always allow COMMAND_SET_REPEAT_MODE';
    let already = false;
    for (const l of lines) {
      if (l.includes(marker)) { already = true; break; }
    }
    if (already) {
      log('zom.smali: already patched');
    } else {
      let idx = -1;
      for (let i = 0; i < lines.length; i++) {
        if (lines[i].trim() === 'xor-int/lit8 v9, v26, 0x1') {
          const windowText = lines.slice(Math.max(0, i - 10), i + 8).join('\n');
          if (windowText.includes('const/16 v7, 0xf') && windowText.includes('Lbjh;->O(IZ)V')) {
            idx = i;
            break;
          }
        }
      }
      if (idx < 0) {
        throw new PatchError('zom.smali: anchor for COMMAND_SET_REPEAT_MODE (xor-int/lit8 v9, v26, 0x1 near const/16 v7, 0xf / Lbjh;->O(IZ)V) not found');
      }
      lines.splice(idx, 1, '    ' + marker, '    const/4 v9, 0x0');
      saveTextLines(zomPath, lines, nl);
      log('zom.smali: PATCHED (COMMAND_SET_REPEAT_MODE 15 always available)');
      changedCount++;
    }
  }

  // ---- 5. smali_classes2/t2n.smali: intercept OriginPlayer PLAY_MODE custom action in legacy stub
  // OriginPlayer (CooperateController.N) sends sendCustomAction("vivomusicmix.media.action.PLAY_MODE",
  // {vivomusicmix.media.metadata.LOOP_MODE=1|2|3}) via MediaControllerCompat, which lands in t2n.n(String, Bundle).
  // Media3 drops unknown custom actions at the session-command availability gate (r45.I), so handle it here.
  {
    const t2nPath = path.join(root, 'smali_classes2', 't2n.smali');
    if (!fs.existsSync(t2nPath)) throw new PatchError(`Required smali file not found: ${t2nPath}`);
    const { lines, nl } = splitTextLines(readUtf8(t2nPath));
    const marker = '# island: intercept vivo PLAY_MODE custom action';
    let already = false;
    for (const l of lines) {
      if (l.includes(marker)) { already = true; break; }
    }
    if (already) {
      log('t2n.smali: already patched');
    } else {
      let methodStart = -1;
      for (let i = 0; i < lines.length; i++) {
        if (/^\.method\s+public\s+final\s+n\(Ljava\/lang\/String;Landroid\/os\/Bundle;\)V$/.test(lines[i].trim())) {
          methodStart = i;
          break;
        }
      }
      if (methodStart < 0) throw new PatchError('t2n.smali: method n(String, Bundle) not found');
      let methodEnd = -1;
      for (let i = methodStart + 1; i < lines.length; i++) {
        if (lines[i].trim() === '.end method') { methodEnd = i; break; }
      }
      if (methodEnd < 0) throw new PatchError('t2n.smali: .end method for n(String, Bundle) not found');
      let localsIdx = -1;
      for (let i = methodStart + 1; i < methodEnd; i++) {
        const t = lines[i].trim();
        if (t === '.locals 2') { localsIdx = i; break; }
        if (/^\.locals\s+\d+$/.test(t) || /^\.registers\s+\d+$/.test(t)) {
          throw new PatchError(`t2n.smali: unexpected '${t}' in n(String, Bundle); refusing to patch blindly`);
        }
        if (t !== '' && !t.startsWith('.') && !t.startsWith('#')) {
          throw new PatchError('t2n.smali: instructions before .locals in n(String, Bundle); refusing to patch blindly');
        }
      }
      if (localsIdx < 0) throw new PatchError('t2n.smali: .locals 2 not found in n(String, Bundle)');
      const label = ':island_vivo_custom_orig';
      for (const l of lines) {
        if (l.trim() === label) throw new PatchError(`t2n.smali: label ${label} already exists`);
      }
      const inject = [
        '    ' + marker,
        '    invoke-static {p1, p2}, Lcom/kolla/ymisland/IslandPatch;->onVivoCustomAction(Ljava/lang/String;Landroid/os/Bundle;)Z',
        '',
        '    move-result v0',
        '',
        '    if-eqz v0, ' + label,
        '',
        '    return-void',
        '',
        '    ' + label,
      ];
      lines.splice(localsIdx + 1, 0, ...inject);
      saveTextLines(t2nPath, lines, nl);
      log('t2n.smali: PATCHED (vivo PLAY_MODE custom action interceptor inserted into n(String, Bundle))');
      changedCount++;
    }
  }

  // ---- 6. smali/e4f.smali: hook onStart() -> IslandSettingsUi (Settings/About mod UI)
  changedCount += patchSettingsUi(root, log);

  return { changed: changedCount, relocatedDir: relocDir };
}

function moveOverwrite(src, dst) {
  try {
    fs.renameSync(src, dst);
  } catch (err) {
    if (err && err.code === 'EXDEV') {
      fs.copyFileSync(src, dst);
      fs.unlinkSync(src);
    } else {
      throw err;
    }
  }
}

// ---------------------------------------------------------------- 2. browse (apply-browse-patches.ps1)

// Patches one method: adds 1 locals register (vN, where N = old locals) and inserts the
// trampoline right after .locals. Returns 'patched' or 'already'.
function patchSmaliMethod(filePath, methodPattern, marker, bodyTemplate, label) {
  const base = path.basename(filePath);
  const { lines, nl } = splitTextLines(readUtf8(filePath));
  const re = new RegExp(methodPattern);
  let methodStart = -1;
  for (let i = 0; i < lines.length; i++) {
    if (re.test(lines[i].trim())) { methodStart = i; break; }
  }
  if (methodStart < 0) throw new PatchError(`${base}: method matching /${methodPattern}/ not found`);
  let methodEnd = -1;
  for (let i = methodStart + 1; i < lines.length; i++) {
    if (lines[i].trim() === '.end method') { methodEnd = i; break; }
  }
  if (methodEnd < 0) throw new PatchError(`${base}: .end method not found for /${methodPattern}/`);
  for (let i = methodStart; i < methodEnd; i++) {
    if (lines[i].includes(marker)) return 'already';
  }

  let localsIdx = -1;
  let localsVal = -1;
  for (let i = methodStart + 1; i < methodEnd; i++) {
    const t = lines[i].trim();
    let m = /^\.locals\s+(\d+)$/.exec(t);
    if (m) { localsIdx = i; localsVal = parseInt(m[1], 10); break; }
    if (/^\.registers\s+\d+$/.test(t)) {
      throw new PatchError(`${base}: method /${methodPattern}/ uses .registers; refusing to patch blindly`);
    }
    if (t !== '' && !t.startsWith('.') && !t.startsWith('#')) {
      throw new PatchError(`${base}: first instruction before .locals in /${methodPattern}/; refusing`);
    }
  }
  if (localsIdx < 0) throw new PatchError(`${base}: .locals directive not found in /${methodPattern}/`);

  const scratch = 'v' + localsVal;
  const newLocals = localsVal + 1;
  // Make sure the original method body does not use numeric register vN (which becomes our scratch).
  const regRe = new RegExp(`(?<![A-Za-z0-9_])${scratch}(?![0-9A-Za-z_])`);
  for (let i = methodStart + 1; i < methodEnd; i++) {
    if (regRe.test(lines[i])) {
      throw new PatchError(`${base}: register ${scratch} is already used in /${methodPattern}/; refusing`);
    }
  }

  const oldLocalsLine = lines[localsIdx];
  let indent = '    ';
  const im = /^(\s*)\.locals/.exec(oldLocalsLine);
  if (im) indent = im[1];
  lines[localsIdx] = indent + '.locals ' + newLocals;

  const inject = bodyTemplate.map((tpl) => {
    const code = tpl.replaceAll('{R}', scratch).replaceAll('{LABEL}', label);
    if (code.startsWith(':')) return code;
    if (code === '') return '';
    return indent + code;
  });
  lines.splice(localsIdx + 1, 0, ...inject);
  saveTextLines(filePath, lines, nl);
  return 'patched';
}

function patchBrowse(root, log) {
  const exmPath = path.join(root, 'smali_classes2', 'exm.smali');
  const qwmPath = path.join(root, 'smali_classes2', 'qwm.smali');
  for (const p of [exmPath, qwmPath]) {
    if (!fs.existsSync(p)) throw new PatchError(`Required smali file not found: ${p}`);
  }
  let changed = 0;
  const results = [];
  const run = (filePath, methodPattern, marker, label, bodyTemplate) => {
    const res = patchSmaliMethod(filePath, methodPattern, marker, bodyTemplate, label);
    if (res === 'patched') changed++;
    return res;
  };

  // exm.smali
  let res = run(exmPath,
    '^\\.method\\s+(?:public\\s+)?final\\s+H\\(Lu0n;Ljava/lang/String;ILswm;\\)Lu1l;$',
    'Lcom/kolla/ymisland/IslandBrowse;->onGetChildren',
    ':island_browse_H_orig',
    [
      'invoke-static/range {p1 .. p4}, Lcom/kolla/ymisland/IslandBrowse;->onGetChildren(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;)Ljava/lang/Object;',
      '',
      'move-result-object {R}',
      '',
      'if-eqz {R}, {LABEL}',
      '',
      'check-cast {R}, Lu1l;',
      '',
      'return-object {R}',
      '',
      '{LABEL}',
    ]);
  results.push(`exm.H(Lu0n;Ljava/lang/String;ILswm;)Lu1l: ${res}`);

  res = run(exmPath,
    '^\\.method\\s+(?:public\\s+)?final\\s+J\\(Lu0n;Ljava/lang/String;Lswm;\\)Lkji;$',
    'Lcom/kolla/ymisland/IslandBrowse;->onSubscribe',
    ':island_browse_J_orig',
    [
      'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onSubscribe(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;',
      '',
      'move-result-object {R}',
      '',
      'if-eqz {R}, {LABEL}',
      '',
      'check-cast {R}, Lkji;',
      '',
      'return-object {R}',
      '',
      '{LABEL}',
    ]);
  results.push(`exm.J(Lu0n;Ljava/lang/String;Lswm;)Lkji: ${res}`);

  // qwm.smali
  res = run(qwmPath,
    '^\\.method\\s+(?:public\\s+)?final\\s+b\\(Lu0n;Lswm;\\)Lwkk;$',
    'Lcom/kolla/ymisland/IslandBrowse;->onGetLibraryRoot',
    ':island_browse_b_orig',
    [
      'invoke-static/range {p1 .. p2}, Lcom/kolla/ymisland/IslandBrowse;->onGetLibraryRoot(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;',
      '',
      'move-result-object {R}',
      '',
      'if-eqz {R}, {LABEL}',
      '',
      'check-cast {R}, Lwkk;',
      '',
      'return-object {R}',
      '',
      '{LABEL}',
    ]);
  results.push(`qwm.b(Lu0n;Lswm;)Lwkk: ${res}`);

  res = run(qwmPath,
    '^\\.method\\s+(?:public\\s+)?final\\s+e\\(Ltwm;Lu0n;Ljava/lang/String;\\)Lkji;$',
    'Lcom/kolla/ymisland/IslandBrowse;->onGetItem',
    ':island_browse_e_orig',
    [
      'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onGetItem(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;',
      '',
      'move-result-object {R}',
      '',
      'if-eqz {R}, {LABEL}',
      '',
      'check-cast {R}, Lkji;',
      '',
      'return-object {R}',
      '',
      '{LABEL}',
    ]);
  results.push(`qwm.e(Ltwm;Lu0n;Ljava/lang/String;)Lkji: ${res}`);

  res = run(qwmPath,
    '^\\.method\\s+(?:public\\s+)?final\\s+c\\(Ltwm;Lu0n;Ljava/util/List;\\)Lu1l;$',
    'Lcom/kolla/ymisland/IslandBrowse;->onAddMediaItems',
    ':island_browse_c_orig',
    [
      'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onAddMediaItems(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/List;)Ljava/lang/Object;',
      '',
      'move-result-object {R}',
      '',
      'if-eqz {R}, {LABEL}',
      '',
      'check-cast {R}, Lu1l;',
      '',
      'return-object {R}',
      '',
      '{LABEL}',
    ]);
  results.push(`qwm.c(Ltwm;Lu0n;Ljava/lang/String;)Lu1l: ${res}`);

  for (const r of results) log(r);
  log(`Done. Changed methods: ${changed}`);
  return { changed, results };
}

// ---------------------------------------------------------------- 3. legacy gates (apply-legacy-gates.ps1)

function patchGate(filePath, methodPattern, marker, oldBlock, newBlock) {
  if (!fs.existsSync(filePath)) throw new PatchError(`Required smali file not found: ${filePath}`);
  const base = path.basename(filePath);
  const text = readUtf8(filePath);
  if (text.includes(marker)) return 'already';

  const nl = text.includes('\r\n') ? '\r\n' : '\n';
  let norm = text.replace(/\r\n/g, '\n');
  const old = oldBlock.replace(/\r\n/g, '\n');
  const neu = newBlock.replace(/\r\n/g, '\n');

  if (!new RegExp(methodPattern, 'm').test(norm)) {
    throw new PatchError(`${base}: method matching /${methodPattern}/ not found`);
  }
  const parts = norm.split(old);
  const count = parts.length - 1;
  if (count !== 1) {
    throw new PatchError(`${base}: expected exactly 1 gate block for '${marker}', found ${count}`);
  }
  norm = parts[0] + neu + parts.slice(1).join(old);
  if (nl === '\r\n') norm = norm.replace(/\n/g, '\r\n');
  fs.writeFileSync(filePath, norm, { encoding: 'utf8' });
  return 'patched';
}

function patchLegacyGates(root, log) {
  const smali2 = path.join(root, 'smali_classes2');
  const zwmPath = path.join(smali2, 'zwm.smali');
  const r4aPath = path.join(smali2, 'r4a.smali');
  const rs2Path = path.join(smali2, 'rs2.smali');
  const results = [];
  let changed = 0;

  const run = (filePath, methodPattern, marker, oldBlock, newBlock, label) => {
    const res = patchGate(filePath, methodPattern, marker, oldBlock, newBlock);
    if (res === 'patched') changed++;
    results.push(`${label}: ${res}`);
  };

  // zwm.e (first path, exm.I != null)
  run(zwmPath, '^\\.method public final e\\(Landroid/os/Bundle;\\)Lehl;$',
    'island: skip LIBRARY_GET_LIBRARY_ROOT session-command gate',
    [
      '    .line 89',
      '    invoke-virtual {v5, v12}, Lvvz;->a(I)Z',
      '',
      '    .line 90',
      '    .line 91',
      '    .line 92',
      '    move-result v7',
      '',
      '    .line 93',
      '    if-nez v7, :cond_1',
      '',
      '    .line 94',
      '    .line 95',
      '    goto/16 :goto_4',
      '',
      '    .line 96',
      '    .line 97',
      '    :cond_1',
    ].join('\n'),
    [
      '    .line 89',
      '    # island: skip LIBRARY_GET_LIBRARY_ROOT session-command gate for vivo legacy browse',
      '    .line 97',
      '    :cond_1',
    ].join('\n'),
    'zwm.e root gate (path 1)');

  // zwm.e (active path, exm.I == null)
  run(zwmPath, '^\\.method public final e\\(Landroid/os/Bundle;\\)Lehl;$',
    'island: skip LIBRARY_GET_LIBRARY_ROOT gate on the active legacy onGetRoot path',
    [
      '    :cond_7',
      '    invoke-virtual {v7, v3, v12}, Lr45;->H(Lu0n;I)Z',
      '',
      '    .line 228',
      '    .line 229',
      '    .line 230',
      '    move-result v0',
      '',
      '    .line 231',
      '    if-nez v0, :cond_8',
      '',
      '    .line 232',
      '    .line 233',
      '    :goto_4',
      '    return-object v13',
      '',
      '    .line 234',
      '    :cond_8',
    ].join('\n'),
    [
      '    :cond_7',
      '    # island: skip LIBRARY_GET_LIBRARY_ROOT gate on the active legacy onGetRoot path',
      '    goto :cond_8',
      '',
      '    :goto_4',
      '    return-object v13',
      '',
      '    .line 234',
      '    :cond_8',
    ].join('\n'),
    'zwm.e root gate (active path)');

  // r4a.run (onLoadItem -> qwm.e)
  run(r4aPath, '^\\.method public final run\\(\\)V$',
    'island: skip LIBRARY_GET_ITEM session-command gate for vivo',
    [
      '    :cond_2b',
      '    const v8, 0xc354',
      '',
      '    .line 1393',
      '    .line 1394',
      '    .line 1395',
      '    invoke-virtual {v7, v5, v8}, Lr45;->H(Lu0n;I)Z',
      '',
      '    .line 1396',
      '    .line 1397',
      '    .line 1398',
      '    move-result v7',
      '',
      '    .line 1399',
      '    if-nez v7, :cond_2c',
      '',
      '    .line 1400',
      '    .line 1401',
      '    invoke-virtual {v6, v3}, Lkqm;->f(Ljava/lang/Object;)V',
      '',
      '    .line 1402',
      '    .line 1403',
      '    .line 1404',
      '    goto :goto_1e',
      '',
      '    .line 1405',
      '    :cond_2c',
    ].join('\n'),
    [
      '    :cond_2b',
      '    # island: skip LIBRARY_GET_ITEM session-command gate for vivo',
      '    .line 1405',
      '    :cond_2c',
    ].join('\n'),
    'r4a.run GET_ITEM gate');

  // r4a.run (onSubscribe gate)
  run(r4aPath, '^\\.method public final run\\(\\)V$',
    'island: skip LIBRARY_SUBSCRIBE session-command gate for vivo',
    [
      '    :cond_2d',
      '    const v5, 0xc351',
      '',
      '    .line 1480',
      '    .line 1481',
      '    .line 1482',
      '    invoke-virtual {v1, v2, v5}, Lr45;->H(Lu0n;I)Z',
      '',
      '    .line 1483',
      '    .line 1484',
      '    .line 1485',
      '    move-result v1',
      '',
      '    .line 1486',
      '    if-nez v1, :cond_2e',
      '',
      '    .line 1487',
      '    .line 1488',
      '    goto :goto_1f',
      '',
      '    .line 1489',
      '    :cond_2e',
    ].join('\n'),
    [
      '    :cond_2d',
      '    # island: skip LIBRARY_SUBSCRIBE session-command gate for vivo',
      '    .line 1489',
      '    :cond_2e',
    ].join('\n'),
    'r4a.run SUBSCRIBE gate');

  // rs2.run (onLoadChildren -> exm.H)
  run(rs2Path, '^\\.method public final run\\(\\)V$',
    'island: skip LIBRARY_GET_CHILDREN session-command gate for vivo',
    [
      '    :cond_3',
      '    const v10, 0xc353',
      '',
      '    .line 169',
      '    .line 170',
      '    .line 171',
      '    invoke-virtual {v9, v5, v10}, Lr45;->H(Lu0n;I)Z',
      '',
      '    .line 172',
      '    .line 173',
      '    .line 174',
      '    move-result v9',
      '',
      '    .line 175',
      '    if-nez v9, :cond_4',
      '',
      '    .line 176',
      '    .line 177',
      '    invoke-virtual {v6, v2}, Lkqm;->f(Ljava/lang/Object;)V',
      '',
      '    .line 178',
      '    .line 179',
      '    .line 180',
      '    goto :goto_1',
      '',
      '    .line 181',
      '    :cond_4',
    ].join('\n'),
    [
      '    :cond_3',
      '    # island: skip LIBRARY_GET_CHILDREN session-command gate for vivo',
      '    .line 181',
      '    :cond_4',
    ].join('\n'),
    'rs2.run GET_CHILDREN gate');

  for (const r of results) log(r);
  log(`Done. Changed gates: ${changed}`);
  return { changed, results };
}

// ---------------------------------------------------------------- public API

/**
 * Apply the core, browse and legacy-gate patches to an apktool smali root (idempotent).
 * @param {string} root apktool output directory (containing smali/, smali_classes2/, smali_classes3/)
 * @param {{core?: boolean, browse?: boolean, legacyGates?: boolean, log?: (msg: string) => void}} [opts]
 * @returns {{changed: number, core: object|null, browse: object|null, legacyGates: object|null}}
 */
export function patchSmaliTree(root, opts = {}) {
  const { core = true, browse = true, legacyGates = true, log = () => {} } = opts;
  if (!fs.existsSync(root) || !fs.statSync(root).isDirectory()) {
    throw new PatchError(`Root not found: ${root}`);
  }
  const rootPath = path.resolve(root);
  const report = { changed: 0, core: null, browse: null, legacyGates: null };
  if (core) {
    report.core = patchCore(rootPath, log);
    report.changed += report.core.changed;
  }
  if (browse) {
    report.browse = patchBrowse(rootPath, log);
    report.changed += report.browse.changed;
  }
  if (legacyGates) {
    report.legacyGates = patchLegacyGates(rootPath, log);
    report.changed += report.legacyGates.changed;
  }
  log(`All smali patches done. Changes: ${report.changed} (root: ${rootPath})`);
  return report;
}

// ---------------------------------------------------------------- CLI

function isMain() {
  if (!process.argv[1]) return false;
  try {
    const a = fs.realpathSync(process.argv[1]);
    const b = fs.realpathSync(fileURLToPath(import.meta.url));
    return process.platform === 'win32' ? a.toLowerCase() === b.toLowerCase() : a === b;
  } catch {
    return false;
  }
}

if (isMain()) {
  const args = process.argv.slice(2);
  let root = null;
  let only = [];
  let json = false;
  for (let i = 0; i < args.length; i++) {
    const a = args[i];
    if (a === '--json') json = true;
    else if (a === '--only') only.push(args[++i]);
    else if (a === '--help' || a === '-h') {
      console.log('usage: node patch-smali.mjs <apktool-dir> [--only core|browse|gates]... [--json]');
      process.exit(0);
    } else if (a.startsWith('--')) {
      console.error('unknown arg ' + a);
      process.exit(2);
    } else if (!root) root = a;
    else { console.error('unexpected arg ' + a); process.exit(2); }
  }
  if (!root) {
    console.error('usage: node patch-smali.mjs <apktool-dir> [--only core|browse|gates]... [--json]');
    process.exit(2);
  }
  const valid = new Set(['core', 'browse', 'gates']);
  for (const o of only) if (!valid.has(o)) { console.error('unknown --only value: ' + o); process.exit(2); }
  const opts = {
    core: only.length === 0 || only.includes('core'),
    browse: only.length === 0 || only.includes('browse'),
    legacyGates: only.length === 0 || only.includes('gates'),
  };
  if (json) opts.log = () => {}; else opts.log = (m) => console.log(m);
  try {
    const report = patchSmaliTree(root, opts);
    if (json) console.log(JSON.stringify(report, null, 2));
  } catch (err) {
    console.error('ERROR: ' + (err && err.message ? err.message : String(err)));
    process.exit(1);
  }
}
