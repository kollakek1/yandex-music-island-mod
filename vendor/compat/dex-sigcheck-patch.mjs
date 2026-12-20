// dex-sigcheck-patch.mjs — bypass Passport SDK "releaseRuntimeChecks" signature check in classes.dex.
//
// Target: class Lb03; method private final k(Ljava/lang/Object;)Ljava/lang/Object; (classes.dex of Yandex Music 2026.12.2).
// Original logic (smali/b03.smali:926-930):
//     :goto_5
//     if-eqz v2, :cond_10      ; v2 == 0 -> "unknown signature and application is not debuggable: crash"
//     goto :goto_7            ; success -> return Unit
//     :cond_10 ... crash path: Log.e("PassportRuntime", "Passport initial error: ...") + post y91 (kill process, System.exit(0))
// Patch: retarget `if-eqz v2, ...` to the same label as the following `goto` (:goto_7). Both branches then return Unit.
// Only 2 bytes change (the 16-bit branch offset); dex signature (SHA-1) + checksum (adler32) are recomputed.
//
// Usage:
//   node dex-sigcheck-patch.mjs <in.apk|classes.dex> <out-file> [--dex-out] [--verify]
//   --dex-out : write raw patched classes.dex; otherwise write a patched APK (only classes.dex replaced).
//   --verify  : also print the decoded instructions around the patched branch (built-in decoder).
import fs from 'node:fs';
import crypto from 'node:crypto';
import zlib from 'node:zlib';

const SIG_LOCAL = 0x04034b50, SIG_CD = 0x02014b50, SIG_EOCD = 0x06054b50;

// ---------------- dex parsing helpers
function readUleb(buf, p) {
  let result = 0, shift = 0, b;
  do { b = buf[p++]; result |= (b & 0x7f) << shift; shift += 7; } while (b & 0x80);
  return [result >>> 0, p];
}

function parseDexHeader(buf) {
  if (buf.toString('latin1', 0, 4) !== 'dex\n') throw new Error('not a dex file');
  return {
    fileSize: buf.readUInt32LE(32), headerSize: buf.readUInt32LE(36),
    stringIdsSize: buf.readUInt32LE(56), stringIdsOff: buf.readUInt32LE(60),
    typeIdsSize: buf.readUInt32LE(64), typeIdsOff: buf.readUInt32LE(68),
    protoIdsSize: buf.readUInt32LE(72), protoIdsOff: buf.readUInt32LE(76),
    fieldIdsSize: buf.readUInt32LE(80), fieldIdsOff: buf.readUInt32LE(84),
    methodIdsSize: buf.readUInt32LE(88), methodIdsOff: buf.readUInt32LE(92),
    classDefsSize: buf.readUInt32LE(96), classDefsOff: buf.readUInt32LE(100),
  };
}
function dexString(buf, h, idx) {
  const off = buf.readUInt32LE(h.stringIdsOff + idx * 4);
  let p = off;
  [ , p] = readUleb(buf, p);
  let end = p; while (buf[end] !== 0) end++;
  return buf.toString('utf8', p, end);
}
function dexType(buf, h, idx) { return dexString(buf, h, buf.readUInt32LE(h.typeIdsOff + idx * 4)); }
function dexProto(buf, h, idx) {
  const off = h.protoIdsOff + idx * 12;
  const ret = dexType(buf, h, buf.readUInt32LE(off + 4));
  const paramsOff = buf.readUInt32LE(off + 8);
  let params = '';
  if (paramsOff) {
    const n = buf.readUInt32LE(paramsOff);
    for (let i = 0; i < n; i++) params += dexType(buf, h, buf.readUInt16LE(paramsOff + 4 + i * 2));
  }
  return '(' + params + ')' + ret;
}
function dexMethod(buf, h, idx) {
  const off = h.methodIdsOff + idx * 8;
  const cls = dexType(buf, h, buf.readUInt16LE(off));
  const proto = dexProto(buf, h, buf.readUInt16LE(off + 2));
  const name = dexString(buf, h, buf.readUInt32LE(off + 4));
  return { cls, proto, name };
}
function dexField(buf, h, idx) {
  const off = h.fieldIdsOff + idx * 8;
  return { cls: dexType(buf, h, buf.readUInt16LE(off)), type: dexType(buf, h, buf.readUInt16LE(off + 2)), name: dexString(buf, h, buf.readUInt32LE(off + 4)) };
}

// Dalvik opcode width in 16-bit code units
function insnWidth(op, hi) {
  if (op === 0x00 && (hi === 0x01 || hi === 0x02 || hi === 0x03)) return -1; // pseudo payload, handled by caller
  if (op <= 0x0d) return 1;            // 10x, 12x, 11n, 11x, 10t
  if (op <= 0x12) return 1;            // return*, const/4
  if (op === 0x13 || op === 0x15 || op === 0x16 || op === 0x19) return 2; // const/16, const/high16, const-wide/16, const-wide/high16
  if (op === 0x14 || op === 0x17) return 3; // const (31i), const-wide/32
  if (op === 0x18) return 5;           // const-wide (51l)
  if (op === 0x1a || op === 0x1c || op === 0x1f || op === 0x20 || op === 0x22 || op === 0x23) return 2; // 21c
  if (op === 0x1b) return 3;           // const-string/jumbo
  if (op >= 0x1d && op <= 0x1e) return 1; // 11x
  if (op === 0x21) return 1;           // array-length 12x
  if (op >= 0x24 && op <= 0x26) return 3; // 35c/3rc (filled-new-array, fill-array-data is 31t)
  if (op === 0x27) return 1;           // throw 11x
  if (op === 0x28) return 1;           // goto 10t
  if (op === 0x29) return 2;           // goto/16 20t
  if (op === 0x2a) return 3;           // goto/32 30t
  if (op >= 0x2b && op <= 0x2c) return 3; // packed/sparse-switch 31t
  if (op >= 0x2d && op <= 0x3d) return 2; // cmp*, if-* 23x/22t
  if (op >= 0x44 && op <= 0x6d) return 2; // aget/aput/iget/iput/sget/sput (22c/21c/23x)
  if (op >= 0x6e && op <= 0x72) return 3; // invoke-kind 35c
  if (op >= 0x74 && op <= 0x78) return 3; // invoke-kind/range 3rc
  if (op >= 0x7b && op <= 0x8f) return 1; // unop 12x
  if (op >= 0x90 && op <= 0xaf) return 2; // binop 23x
  if (op >= 0xb0 && op <= 0xcf) return 1; // binop/2addr 12x
  if (op >= 0xd0 && op <= 0xd7) return 2; // binop/lit16 22s
  if (op >= 0xd8 && op <= 0xe2) return 2; // binop/lit8 22b
  if (op >= 0xfa && op <= 0xfb) return 4; // invoke-polymorphic 45cc/4rcc
  if (op >= 0xfc && op <= 0xfd) return 3;
  if (op === 0xfe) return 2;           // const-method-handle 21c
  if (op === 0xff) return 2;           // const-method-type 21c
  return 1;
}

function parseClassData(buf, off) {
  let p = off;
  let v; [v, p] = readUleb(buf, p); const staticFields = v;
  [v, p] = readUleb(buf, p); const instanceFields = v;
  [v, p] = readUleb(buf, p); const directMethods = v;
  [v, p] = readUleb(buf, p); const virtualMethods = v;
  for (let i = 0; i < staticFields + instanceFields; i++) { [ , p] = readUleb(buf, p); [ , p] = readUleb(buf, p); }
  const methods = [];
  for (const kind of ['direct', 'virtual']) {
    const n = kind === 'direct' ? directMethods : virtualMethods;
    let idx = 0;
    for (let i = 0; i < n; i++) {
      let diff, flags, codeOff;
      [diff, p] = readUleb(buf, p); [flags, p] = readUleb(buf, p); [codeOff, p] = readUleb(buf, p);
      idx += diff;
      methods.push({ kind, methodIdx: idx, flags, codeOff });
    }
  }
  return methods;
}

function findTargetMethod(buf) {
  const h = parseDexHeader(buf);
  for (let c = 0; c < h.classDefsSize; c++) {
    const off = h.classDefsOff + c * 32;
    const clsIdx = buf.readUInt32LE(off);
    const clsName = dexType(buf, h, clsIdx);
    if (clsName !== 'Lb03;') continue;
    const classDataOff = buf.readUInt32LE(off + 24);
    const methods = parseClassData(buf, classDataOff);
    for (const m of methods) {
      const desc = dexMethod(buf, h, m.methodIdx);
      if (desc.name === 'k' && desc.proto === '(Ljava/lang/Object;)Ljava/lang/Object;') return { h, m, desc };
    }
  }
  throw new Error('method Lb03;->k(Ljava/lang/Object;)Ljava/lang/Object; not found');
}

function decodeMethod(buf, codeOff, h) {
  const insnsSize = buf.readUInt32LE(codeOff + 12);
  const insnsStart = codeOff + 16;
  const insns = new Uint16Array(insnsSize);
  for (let i = 0; i < insnsSize; i++) insns[i] = buf.readUInt16LE(insnsStart + i * 2);
  const list = [];
  let pc = 0;
  while (pc < insnsSize) {
    const u0 = insns[pc];
    const op = u0 & 0xff, hi = u0 >> 8;
    let w = insnWidth(op, hi);
    if (op === 0x00 && (hi === 0x01 || hi === 0x02 || hi === 0x03)) {
      // payload: 0x0100 packed-switch, 0x0200 sparse-switch, 0x0300 fill-array-data
      if (hi === 0x01) { const size = insns[pc + 1]; w = 4 + size * 2; }
      else if (hi === 0x02) { const size = insns[pc + 1]; w = 2 + size * 4; }
      else { const ew = insns[pc + 1]; const size = insns[pc + 2] | (insns[pc + 3] << 16); w = 4 + Math.ceil((size * ew) / 2); }
      list.push({ pc, op, hi, w, payload: true });
      pc += w; continue;
    }
    const ins = { pc, op, hi, w, u0 };
    if (op === 0x28) { let a = (u0 >> 8); if (a & 0x80) a -= 256; ins.branch = pc + a; ins.kind = 'goto'; }
    else if (op === 0x29) { ins.branch = pc + (insns[pc + 1] << 16 >> 16); ins.kind = 'goto/16'; }
    else if (op === 0x2a) { ins.branch = pc + insns[pc + 1] + (insns[pc + 2] << 16); ins.kind = 'goto/32'; }
    else if (op >= 0x32 && op <= 0x3d) {
      const a = insns[pc + 1];
      ins.branch = pc + (a << 16 >> 16);
      ins.kind = 'if';
    }
    if (op >= 0x52 && op <= 0x6d) { // iget/iput/sget/sput 21c/22c: field index in next unit
      ins.fieldIdx = insns[pc + 1];
    }
    if (op >= 0x6e && op <= 0x72) { // invoke-kind 35c: method@BBBB in unit1
      ins.methodIdx = insns[pc + 1];
    }
    list.push(ins);
    pc += w;
  }
  return { insnsSize, insns, insnsStart, list };
}
function insnText(buf, h, ins) {
  let s = `pc=0x${ins.pc.toString(16)} op=0x${ins.op.toString(16)}`;
  if (ins.branch !== undefined) s += ` (${ins.kind} -> 0x${(ins.branch >>> 0).toString(16)})`;
  if (ins.fieldIdx !== undefined) { try { const f = dexField(buf, h, ins.fieldIdx); s += ` field=${f.cls}->${f.name}:${f.type}`; } catch (e) {} }
  if (ins.methodIdx !== undefined) { try { const m = dexMethod(buf, h, ins.methodIdx); s += ` method=${m.cls}->${m.name}${m.proto}`; } catch (e) {} }
  return s;
}

function patchDex(buf) {
  const { h, m, desc } = findTargetMethod(buf);
  const code = decodeMethod(buf, m.codeOff, h);
  const list = code.list;
  // success block: "sget-object p0, Lkotlin/Unit;->a" immediately followed by "return-object p0" (v8, .locals 8)
  let retTarget = -1;
  for (let i = 0; i + 1 < list.length; i++) {
    const a = list[i], b = list[i + 1];
    if (a.op === 0x62 && b.op === 0x11 && b.hi === 0x08 && a.fieldIdx !== undefined) {
      try { if (dexField(buf, h, a.fieldIdx).name === 'a' && dexField(buf, h, a.fieldIdx).cls === 'Lkotlin/Unit;') { retTarget = a.pc; break; } } catch (e) {}
    }
  }
  if (retTarget < 0) retTarget = list.length >= 2 ? list[list.length - 2].pc : -1;
  // candidate: if-eqz v2 (opcode 0x38, reg hi=2) followed immediately by goto/goto/16/goto/32 whose target == success block
  let cand = null;
  for (let i = 0; i < list.length; i++) {
    const ins = list[i];
    if (ins.op === 0x38 && ins.hi === 0x02 && ins.w === 2) {
      const next = list[i + 1];
      if (next && (next.op === 0x28 || next.op === 0x29 || next.op === 0x2a) && next.branch === retTarget) {
        cand = { ins, next };
        break;
      }
    }
  }
  if (!cand) throw new Error('signature-check branch pattern not found in Lb03;->k (already patched or different APK version?)');
  const out = Buffer.from(buf);
  const newOffset = retTarget - cand.ins.pc;
  if (newOffset < -32768 || newOffset > 32767) throw new Error('branch offset out of range: ' + newOffset);
  const insnAddr = code.insnsStart + (cand.ins.pc + 1) * 2;
  const oldOffset = out.readInt16LE(insnAddr);
  out.writeInt16LE(newOffset, insnAddr);
  // recompute SHA-1 signature (bytes[32..]) and adler32 checksum (bytes[12..])
  const sha1 = crypto.createHash('sha1').update(out.subarray(32)).digest();
  sha1.copy(out, 12);
  const adler = zlib.adler32 ? zlib.adler32(out.subarray(12)) : adler32(out.subarray(12));
  out.writeUInt32LE(adler >>> 0, 8);
  return { out, info: { method: desc, insnsSize: code.insnsSize, oldOffset, newOffset, pcs: { branchPc: cand.ins.pc, oldTarget: cand.ins.branch, newTarget: retTarget, gotoPc: cand.next.pc }, text: list.slice(Math.max(0, list.indexOf(cand.ins) - 1), list.indexOf(cand.ins) + 4).map(i => insnText(buf, h, i)) } };
}
function adler32(buf) {
  let a = 1, b = 0;
  for (let i = 0; i < buf.length; i++) { a = (a + buf[i]) % 65521; b = (b + a) % 65521; }
  return ((b << 16) | a) >>> 0;
}

// ---------------- minimal zip read/patch (same approach as arsc-tool)
function readZipEntries(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) if (buf.readUInt32LE(i) === SIG_EOCD) { eocd = i; break; }
  if (eocd < 0) throw new Error('EOCD not found');
  const count = buf.readUInt16LE(eocd + 10), cdOffset = buf.readUInt32LE(eocd + 16);
  const entries = []; let p = cdOffset;
  for (let i = 0; i < count; i++) {
    if (buf.readUInt32LE(p) !== SIG_CD) throw new Error('bad CD');
    const flags = buf.readUInt16LE(p + 8), method = buf.readUInt16LE(p + 10), crc = buf.readUInt32LE(p + 16);
    const compSize = buf.readUInt32LE(p + 20), uncompSize = buf.readUInt32LE(p + 24);
    const nameLen = buf.readUInt16LE(p + 28), extraLen = buf.readUInt16LE(p + 30), commentLen = buf.readUInt16LE(p + 32);
    const lho = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
    if (buf.readUInt32LE(lho) !== SIG_LOCAL) throw new Error('bad local header for ' + name);
    const lFlags = buf.readUInt16LE(lho + 6), lTime = buf.readUInt16LE(lho + 10), lDate = buf.readUInt16LE(lho + 12);
    const lNameLen = buf.readUInt16LE(lho + 26), lExtraLen = buf.readUInt16LE(lho + 28);
    const dataStart = lho + 30 + lNameLen + lExtraLen;
    let descLen = 0;
    if (lFlags & 8) { descLen = (dataStart + compSize + 16 <= buf.length && buf.readUInt32LE(dataStart + compSize) === 0x08074b50) ? 16 : 12; }
    entries.push({ name, method, crc, compSize, uncompSize, lho, lFlags, lTime, lDate, lNameLen, lExtraLen, dataStart, descLen, cdPos: p, cdLen: 46 + nameLen + extraLen + commentLen });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}
function rewriteZip(src, replacements) {
  const entries = readZipEntries(src);
  const outParts = []; let outLen = 0; const metas = [];
  for (const e of entries) {
    const rep = replacements.get(e.name);
    if (!rep) {
      const chunk = src.subarray(e.lho, e.dataStart + e.compSize + e.descLen);
      metas.push({ e, offset: outLen, flags: e.lFlags, method: e.method, crc: e.crc, compSize: e.compSize, uncompSize: e.uncompSize });
      outParts.push(chunk); outLen += chunk.length; continue;
    }
    const data = rep.data, method = rep.method ?? e.method;
    const comp = method === 8 ? zlib.deflateRawSync(data, { level: 9 }) : data;
    const crc = zlib.crc32 ? zlib.crc32(data) : crc32(data);
    const nameExtra = src.subarray(e.lho + 30, e.lho + 30 + e.lNameLen + e.lExtraLen);
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(SIG_LOCAL, 0); lh.writeUInt16LE(20, 4); lh.writeUInt16LE(e.lFlags & ~8, 6); lh.writeUInt16LE(method, 8);
    lh.writeUInt16LE(e.lTime, 10); lh.writeUInt16LE(e.lDate, 12); lh.writeUInt32LE(crc >>> 0, 14);
    lh.writeUInt32LE(comp.length, 18); lh.writeUInt32LE(data.length, 22); lh.writeUInt16LE(e.lNameLen, 26); lh.writeUInt16LE(e.lExtraLen, 28);
    metas.push({ e, offset: outLen, flags: e.lFlags & ~8, method, crc: crc >>> 0, compSize: comp.length, uncompSize: data.length });
    outParts.push(lh, nameExtra, comp); outLen += 30 + nameExtra.length + comp.length;
  }
  const cdOffset = outLen; const cdParts = []; let cdLen = 0;
  for (const m of metas) {
    const e = m.e; const cd = Buffer.from(src.subarray(e.cdPos, e.cdPos + e.cdLen));
    cd.writeUInt16LE(m.flags, 8); cd.writeUInt16LE(m.method, 10); cd.writeUInt32LE(m.crc >>> 0, 16); cd.writeUInt32LE(m.compSize, 20); cd.writeUInt32LE(m.uncompSize, 24); cd.writeUInt32LE(m.offset, 42);
    cdParts.push(cd); cdLen += cd.length;
  }
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(SIG_EOCD, 0); eocd.writeUInt16LE(0, 4); eocd.writeUInt16LE(0, 6); eocd.writeUInt16LE(metas.length, 8); eocd.writeUInt16LE(metas.length, 10);
  eocd.writeUInt32LE(cdLen, 12); eocd.writeUInt32LE(cdOffset, 16); eocd.writeUInt16LE(0, 20);
  return Buffer.concat([...outParts, ...cdParts, eocd]);
}
let _ct = null;
function crc32(buf) { if (!_ct) { _ct = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; _ct[n] = c >>> 0; } } let c = 0xffffffff; for (let i = 0; i < buf.length; i++) c = _ct[(c ^ buf[i]) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }

// ---------------- CLI
const args = process.argv.slice(2);
const dexOut = args.includes('--dex-out');
const verify = args.includes('--verify');
const files = args.filter(a => !a.startsWith('--'));
if (files.length !== 2) { console.error('usage: node dex-sigcheck-patch.mjs <in.apk|classes.dex> <out-file> [--dex-out] [--verify]'); process.exit(2); }
const [inFile, outFile] = files;
const inBuf = fs.readFileSync(inFile);
if (inBuf.readUInt32LE(0) === SIG_LOCAL) {
  const entries = readZipEntries(inBuf);
  const e = entries.find(x => x.name === 'classes.dex');
  if (!e) throw new Error('classes.dex not found in APK');
  const raw = inBuf.subarray(e.dataStart, e.dataStart + e.compSize);
  const dex = e.method === 0 ? raw : zlib.inflateRawSync(raw);
  const { out, info } = patchDex(dex);
  console.log(`[ok] ${inFile}: classes.dex ${dex.length} -> ${out.length} bytes; branch pc=0x${info.pcs.branchPc.toString(16)} offset ${info.oldOffset} -> ${info.newOffset} (target pc=0x${info.pcs.newTarget.toString(16)}, same as goto at pc=0x${info.pcs.gotoPc.toString(16)})`);
  if (verify) { console.log('before/after window:'); info.text.forEach(t => console.log('  ' + t)); console.log(`  patched: if-eqz v2 -> pc=0x${(info.pcs.branchPc + info.newOffset >>> 0).toString(16)}`); }
  if (dexOut) fs.writeFileSync(outFile, out);
  else fs.writeFileSync(outFile, rewriteZip(inBuf, new Map([['classes.dex', { data: out, method: 0 }]])));
  console.log(`[ok] wrote ${outFile}${dexOut ? ' (raw classes.dex)' : ' (APK)'}`);
} else {
  const { out, info } = patchDex(inBuf);
  console.log(`[ok] ${inFile}: dex ${inBuf.length} -> ${out.length}; branch pc=0x${info.pcs.branchPc.toString(16)} offset ${info.oldOffset} -> ${info.newOffset} (target pc=0x${info.pcs.newTarget.toString(16)})`);
  if (verify) info.text.forEach(t => console.log('  ' + t));
  fs.writeFileSync(outFile, out);
  console.log(`[ok] wrote ${outFile} (raw classes.dex)`);
}
