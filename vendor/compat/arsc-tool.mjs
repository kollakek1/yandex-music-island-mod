// arsc-tool.mjs — patch resources.arsc (global string pool values + ResTable_package name) inside an APK or raw .arsc.
// No dependencies. Node 18+.
//
// Usage:
//   node arsc-tool.mjs dump   <apk|arsc> [substringFilter]
//   node arsc-tool.mjs patch  <inApk> <outFile> [--arsc-out] [--pkg <newPkgName>] [--replace <old=>new>]...
//   node arsc-tool.mjs verify <apk|arsc> [--pkg <expectedPkgName>] [--expect <old=>new>]... [--absent <string>]...
//
// patch:
//   - without --arsc-out: reads resources.arsc from <inApk>, applies edits, writes a new APK to <outFile>
//     (all other zip entries copied byte-for-byte, resources.arsc stays STORED, signing block is dropped).
//   - with --arsc-out: writes the patched raw resources.arsc to <outFile> (ready for stage/base/resources.arsc).
//
// Edits performed on resources.arsc:
//   1. Global string pool: exact-match string values are re-encoded in place (string count/order unchanged,
//      so every string index and every resource id stays valid). Pool is rebuilt; chunk sizes/offsets updated.
//   2. ResTable_package header name[128] (UTF-16LE, fixed size): renamed to --pkg. In-place, no offset changes.
import fs from 'node:fs';

const SIG_EOCD = 0x06054b50;
const SIG_CD = 0x02014b50;
const SIG_LOCAL = 0x04034b50;

function fail(msg) { console.error('ERROR: ' + msg); process.exit(1); }

// ---------------------------------------------------------------- zip (read + rewrite)

function readZipEntries(buf) {
  // locate EOCD
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) {
    if (buf.readUInt32LE(i) === SIG_EOCD) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('EOCD not found');
  const count = buf.readUInt16LE(eocd + 10);
  const cdSize = buf.readUInt32LE(eocd + 12);
  const cdOffset = buf.readUInt32LE(eocd + 16);
  const entries = [];
  let p = cdOffset;
  for (let i = 0; i < count; i++) {
    if (buf.readUInt32LE(p) !== SIG_CD) throw new Error('bad central directory entry at ' + p);
    const flags = buf.readUInt16LE(p + 8);
    const method = buf.readUInt16LE(p + 10);
    const crc = buf.readUInt32LE(p + 16);
    const compSize = buf.readUInt32LE(p + 20);
    const uncompSize = buf.readUInt32LE(p + 24);
    const nameLen = buf.readUInt16LE(p + 28);
    const extraLen = buf.readUInt16LE(p + 30);
    const commentLen = buf.readUInt16LE(p + 32);
    const lho = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
    // local header
    if (buf.readUInt32LE(lho) !== SIG_LOCAL) throw new Error('bad local header for ' + name);
    const lFlags = buf.readUInt16LE(lho + 6);
    const lMethod = buf.readUInt16LE(lho + 8);
    const lTime = buf.readUInt16LE(lho + 10);
    const lDate = buf.readUInt16LE(lho + 12);
    const lNameLen = buf.readUInt16LE(lho + 26);
    const lExtraLen = buf.readUInt16LE(lho + 28);
    const dataStart = lho + 30 + lNameLen + lExtraLen;
    // descriptor length (after data) for flags bit 3
    let descLen = 0;
    if (lFlags & 8) {
      descLen = 12;
      if (dataStart + compSize + 16 <= buf.length && buf.readUInt32LE(dataStart + compSize) === 0x08074b50) descLen = 16;
    }
    entries.push({ name, flags, method, crc, compSize, uncompSize, lho, lFlags, lMethod, lTime, lDate, lNameLen, lExtraLen, dataStart, descLen, cdPos: p, cdLen: 46 + nameLen + extraLen + commentLen });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return { entries, eocd, cdOffset, cdSize };
}

function readEntryData(buf, e, zlib) {
  const raw = buf.subarray(e.dataStart, e.dataStart + e.compSize);
  if (e.method === 0) return Buffer.from(raw);
  if (e.method === 8) return zlib.inflateRawSync(raw);
  throw new Error('unsupported zip method ' + e.method + ' for ' + e.name);
}

// replacements: Map<entryName, {data: Buffer, method: number}> ; other entries copied byte-for-byte
function rewriteZip(src, replacements, zlib) {
  const { entries, eocd } = readZipEntries(src);
  const outParts = [];
  let outLen = 0;
  const newMeta = [];
  for (const e of entries) {
    const rep = replacements.get(e.name);
    if (!rep) {
      // copy local header + data + descriptor byte-for-byte
      const end = e.dataStart + e.compSize + e.descLen;
      const chunk = src.subarray(e.lho, end);
      newMeta.push({ e, offset: outLen, flags: e.lFlags, method: e.lMethod, crc: e.crc, compSize: e.compSize, uncompSize: e.uncompSize });
      outParts.push(chunk);
      outLen += chunk.length;
      continue;
    }
    const data = rep.data;
    const method = rep.method ?? e.method;
    const comp = method === 8 ? zlib.deflateRawSync(data, { level: 9 }) : data;
    const crc = zlib.crc32 ? zlib.crc32(data) : crc32(data);
    // local header: keep name + extra bytes from original local header, fresh sizes, clear data-descriptor flag
    const nameExtra = src.subarray(e.lho + 30, e.lho + 30 + e.lNameLen + e.lExtraLen);
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(SIG_LOCAL, 0);
    lh.writeUInt16LE(20, 4); // version needed
    lh.writeUInt16LE(e.lFlags & ~0x0008, 6);
    lh.writeUInt16LE(method, 8);
    lh.writeUInt16LE(e.lTime, 10);
    lh.writeUInt16LE(e.lDate, 12);
    lh.writeUInt32LE(crc >>> 0, 14);
    lh.writeUInt32LE(comp.length, 18);
    lh.writeUInt32LE(data.length, 22);
    lh.writeUInt16LE(e.lNameLen, 26);
    lh.writeUInt16LE(e.lExtraLen, 28);
    newMeta.push({ e, offset: outLen, flags: e.lFlags & ~0x0008, method, crc: crc >>> 0, compSize: comp.length, uncompSize: data.length });
    outParts.push(lh, nameExtra, comp);
    outLen += 30 + nameExtra.length + comp.length;
  }
  const cdOffset = outLen;
  const cdParts = [];
  let cdLen = 0;
  for (const m of newMeta) {
    const e = m.e;
    const orig = src.subarray(e.cdPos, e.cdPos + e.cdLen);
    const cd = Buffer.from(orig);
    cd.writeUInt16LE(m.flags, 8);
    cd.writeUInt16LE(m.method, 10);
    cd.writeUInt32LE(m.crc >>> 0, 16);
    cd.writeUInt32LE(m.compSize, 20);
    cd.writeUInt32LE(m.uncompSize, 24);
    cd.writeUInt32LE(m.offset, 42);
    cdParts.push(cd);
    cdLen += cd.length;
  }
  const eocdBuf = Buffer.alloc(22);
  eocdBuf.writeUInt32LE(SIG_EOCD, 0);
  eocdBuf.writeUInt16LE(0, 4);
  eocdBuf.writeUInt16LE(0, 6);
  eocdBuf.writeUInt16LE(newMeta.length, 8);
  eocdBuf.writeUInt16LE(newMeta.length, 10);
  eocdBuf.writeUInt32LE(cdLen, 12);
  eocdBuf.writeUInt32LE(cdOffset, 16);
  eocdBuf.writeUInt16LE(0, 20);
  return Buffer.concat([...outParts, ...cdParts, eocdBuf]);
}

let crcTable = null;
function crc32(buf) {
  if (!crcTable) {
    crcTable = new Uint32Array(256);
    for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; crcTable[n] = c >>> 0; }
  }
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

// ---------------------------------------------------------------- string pool

function decodeString(buf, dataStart, off, utf8) {
  let p = dataStart + off;
  if (utf8) {
    let u16 = buf[p++]; if (u16 & 0x80) u16 = ((u16 & 0x7f) << 8) | buf[p++];
    let len = buf[p++]; if (len & 0x80) len = ((len & 0x7f) << 8) | buf[p++];
    return buf.toString('utf8', p, p + len);
  }
  let len = buf.readUInt16LE(p); p += 2;
  if (len & 0x8000) { len = ((len & 0x7fff) << 16) | buf.readUInt16LE(p); p += 2; }
  return buf.toString('utf16le', p, p + len * 2);
}

function encodeUtf8(str) {
  const bytes = Buffer.from(str, 'utf8');
  const u16len = str.length; // BMP only for our strings (ASCII)
  const b = [];
  if (u16len > 0x7f) { b.push(0x80 | (u16len >> 8), u16len & 0xff); } else b.push(u16len);
  if (bytes.length > 0x7f) { b.push(0x80 | (bytes.length >> 8), bytes.length & 0xff); } else b.push(bytes.length);
  return Buffer.concat([Buffer.from(b), bytes, Buffer.from([0])]);
}

function encodeUtf16(str) {
  const len = str.length;
  const hdr = [];
  if (len > 0x7fff) { hdr.push(0x80 | (len >> 24), (len >> 16) & 0xff, (len >> 8) & 0xff, len & 0xff); } else { hdr.push(len & 0xff, (len >> 8) & 0xff); }
  return Buffer.concat([Buffer.from(hdr), Buffer.from(str, 'utf16le'), Buffer.from([0, 0])]);
}

// Parse a ResStringPool chunk; returns {start, size, headerSize, stringCount, styleCount, flags, utf8, strings[], rawEntries[] (Buffer), stylesBuf}
function parseStringPool(buf, start, what) {
  const type = buf.readUInt16LE(start);
  if (type !== 0x0001) throw new Error(what + ': expected string pool at ' + start + ', got 0x' + type.toString(16));
  const headerSize = buf.readUInt16LE(start + 2);
  const size = buf.readUInt32LE(start + 4);
  const stringCount = buf.readUInt32LE(start + 8);
  const styleCount = buf.readUInt32LE(start + 12);
  const flags = buf.readUInt32LE(start + 16);
  const stringsStart = buf.readUInt32LE(start + 20);
  const stylesStart = buf.readUInt32LE(start + 24);
  const utf8 = !!(flags & 0x100);
  const offsets = [];
  for (let i = 0; i < stringCount; i++) offsets.push(buf.readUInt32LE(start + headerSize + i * 4));
  const styleOffsets = [];
  for (let i = 0; i < styleCount; i++) styleOffsets.push(buf.readUInt32LE(start + headerSize + (stringCount + i) * 4));
  const dataStart = start + stringsStart;
  const dataEnd = stylesStart ? start + stylesStart : start + size;
  const strings = [];
  const rawEntries = [];
  for (let i = 0; i < stringCount; i++) {
    const from = dataStart + offsets[i];
    const to = i + 1 < stringCount ? dataStart + offsets[i + 1] : dataEnd;
    rawEntries.push(Buffer.from(buf.subarray(from, to)));
    strings.push(decodeString(buf, dataStart, offsets[i], utf8));
  }
  const stylesBuf = stylesStart ? Buffer.from(buf.subarray(start + stylesStart, start + size)) : Buffer.alloc(0);
  return { start, size, headerSize, stringCount, styleCount, flags, utf8, strings, rawEntries, styleOffsets, stylesBuf };
}

function buildStringPool(pool, newStrings) {
  const { stringCount, styleCount, flags, utf8, rawEntries, styleOffsets, stylesBuf } = pool;
  const hs = 28;
  const entries = rawEntries.map(b => Buffer.from(b));
  newStrings.forEach((s, origIdx) => { entries[origIdx] = utf8 ? encodeUtf8(s) : encodeUtf16(s); });
  // layout: header(28) + string offsets + style offsets + string data + pad4 + styles data
  const stringsStart = hs + (stringCount + styleCount) * 4;
  let dataLen = 0;
  const offsets = [];
  for (const e of entries) { offsets.push(dataLen); dataLen += e.length; }
  let afterData = stringsStart + dataLen;
  const pad1 = (4 - (afterData % 4)) % 4;
  afterData += pad1;
  const stylesStart = styleCount > 0 ? afterData : 0;
  const total = afterData + (styleCount > 0 ? stylesBuf.length : 0);
  const pad2 = (4 - (total % 4)) % 4;
  const out = Buffer.alloc(total + pad2);
  out.writeUInt16LE(0x0001, 0);
  out.writeUInt16LE(hs, 2);
  out.writeUInt32LE(out.length, 4);
  out.writeUInt32LE(stringCount, 8);
  out.writeUInt32LE(styleCount, 12);
  // clear sorted flag (order of strings may change after replacement)
  out.writeUInt32LE(flags & ~0x1, 16);
  out.writeUInt32LE(stringsStart, 20);
  out.writeUInt32LE(stylesStart, 24);
  for (let i = 0; i < stringCount; i++) out.writeUInt32LE(offsets[i], hs + i * 4);
  for (let i = 0; i < styleCount; i++) out.writeUInt32LE(styleOffsets[i], hs + (stringCount + i) * 4);
  let p = stringsStart;
  for (const e of entries) { e.copy(out, p); p += e.length; }
  if (styleCount > 0) stylesBuf.copy(out, stylesStart);
  return out;
}

// ---------------------------------------------------------------- arsc table

function parseArsc(buf) {
  const type = buf.readUInt16LE(0);
  if (type !== 0x0002) throw new Error('not a resources.arsc (type=0x' + type.toString(16) + ')');
  const headerSize = buf.readUInt16LE(2);
  const size = buf.readUInt32LE(4);
  const packageCount = buf.readUInt32LE(8);
  const pool = parseStringPool(buf, headerSize, 'global pool');
  // top-level chunks after pool
  const packages = [];
  let p = pool.start + pool.size;
  while (p + 8 <= size) {
    const t = buf.readUInt16LE(p);
    const cs = buf.readUInt32LE(p + 4);
    if (cs <= 0 || p + cs > size) throw new Error('bad chunk at ' + p + ' size ' + cs);
    if (t === 0x0200) {
      const id = buf.readUInt32LE(p + 8);
      const name = buf.toString('utf16le', p + 12, p + 12 + 256).replace(/\0.*$/s, '');
      packages.push({ pos: p, size: cs, id, name });
    }
    p += cs;
  }
  return { headerSize, size, packageCount, pool, packages };
}

function patchArsc(buf, { newPkg, replacements }) {
  const info = parseArsc(buf);
  const pool = info.pool;
  const newStrings = new Map(); // idx -> value
  const targets = [...replacements.keys()];
  const notFound = new Set(targets);
  for (let i = 0; i < pool.stringCount; i++) {
    const s = pool.strings[i];
    if (replacements.has(s)) {
      newStrings.set(i, replacements.get(s));
      notFound.delete(s);
    }
  }
  // If a replacement appears multiple times, all occurrences are replaced; targets not found are errors
  if (notFound.size) throw new Error('string(s) not found in global pool: ' + [...notFound].join(' | '));
  const newPoolBuf = buildStringPool(pool, newStrings);
  const rest = buf.subarray(pool.start + pool.size, info.size);
  const out = Buffer.alloc(info.headerSize + newPoolBuf.length + rest.length);
  buf.copy(out, 0, 0, info.headerSize);
  newPoolBuf.copy(out, info.headerSize);
  rest.copy(out, info.headerSize + newPoolBuf.length);
  out.writeUInt32LE(out.length, 4);
  if (newPkg) {
    // patch every ResTable_package name[128]
    let p = info.headerSize + newPoolBuf.length;
    let found = 0;
    while (p + 8 <= out.length) {
      const t = out.readUInt16LE(p);
      const cs = out.readUInt32LE(p + 4);
      if (cs <= 0 || p + cs > out.length) throw new Error('bad chunk after rebuild at ' + p);
      if (t === 0x0200) {
        const oldName = out.toString('utf16le', p + 12, p + 12 + 256).replace(/\0.*$/s, '');
        const enc = Buffer.from(newPkg, 'utf16le');
        if (enc.length > 254) throw new Error('new package name too long for ResTable_package.name[128]');
        out.fill(0, p + 12, p + 12 + 256);
        enc.copy(out, p + 12);
        found++;
        void oldName;
      }
      p += cs;
    }
    if (!found) throw new Error('no ResTable_package chunk found');
  }
  return out;
}

// ---------------------------------------------------------------- CLI

function loadArscBytes(path, { needApk }) {
  const buf = fs.readFileSync(path);
  const isZip = buf.length > 4 && buf.readUInt32LE(0) === SIG_LOCAL;
  if (isZip) {
    return { fromApk: true, apkBuf: buf };
  }
  if (needApk) throw new Error('expected an APK (zip), got raw file: ' + path);
  return { fromApk: false, data: buf };
}

function getArscFromApk(apkBuf) {
  const zlib = requireZlib();
  const { entries } = readZipEntries(apkBuf);
  const e = entries.find(x => x.name === 'resources.arsc');
  if (!e) throw new Error('resources.arsc not found in APK');
  return { data: readEntryData(apkBuf, e, zlib), entry: e };
}

let _zlib = null;
function requireZlib() {
  if (!_zlib) _zlib = process.getBuiltinModule ? process.getBuiltinModule('node:zlib') : globalThis.__zlib;
  return _zlib;
}

async function main() {
  _zlib = await import('node:zlib');
  const [cmd, ...args] = process.argv.slice(2);
  if (!cmd) fail('usage: dump|patch|verify ...');
  if (cmd === 'dump') {
    const file = args[0];
    const filter = args[1] || null;
    const buf = fs.readFileSync(file);
    let arsc;
    if (buf.readUInt32LE(0) === SIG_LOCAL) arsc = getArscFromApk(buf).data;
    else arsc = buf;
    const info = parseArsc(arsc);
    console.log(`arsc size=${info.size} packageCount=${info.packageCount} globalPool: strings=${info.pool.stringCount} styles=${info.pool.styleCount} flags=0x${info.pool.flags.toString(16)} utf8=${info.pool.utf8} poolSize=${info.pool.size}`);
    for (const p of info.packages) console.log(`package id=0x${p.id.toString(16)} name=${JSON.stringify(p.name)} chunkSize=${p.size}`);
    if (filter) {
      for (let i = 0; i < info.pool.stringCount; i++) {
        if (info.pool.strings[i].includes(filter)) console.log(`  str[${i}] = ${JSON.stringify(info.pool.strings[i])}`);
      }
    }
    return;
  }
  if (cmd === 'patch') {
    const [inFile, outFile, ...rest] = args;
    if (!inFile || !outFile) fail('patch <inApk> <outFile> [--arsc-out] [--pkg <name>] [--replace old=>new]...');
    let arscOut = false, newPkg = null;
    const replacements = new Map();
    for (let i = 0; i < rest.length; i++) {
      const a = rest[i];
      if (a === '--arsc-out') arscOut = true;
      else if (a === '--pkg') newPkg = rest[++i];
      else if (a === '--replace') { const s = rest[++i]; const k = s.indexOf('=>'); if (k < 0) fail('bad --replace: ' + s); replacements.set(s.slice(0, k), s.slice(k + 2)); }
      else fail('unknown arg ' + a);
    }
    const apkBuf = fs.readFileSync(inFile);
    const { data: arscOld } = getArscFromApk(apkBuf);
    const arscNew = patchArsc(arscOld, { newPkg, replacements });
    if (arscOut) {
      fs.writeFileSync(outFile, arscNew);
      console.log(`[ok] wrote raw resources.arsc: ${outFile} (${arscNew.length} bytes, old ${arscOld.length})`);
    } else {
      const outApk = rewriteZip(apkBuf, new Map([['resources.arsc', { data: arscNew, method: 0 }]]), _zlib);
      fs.writeFileSync(outFile, outApk);
      console.log(`[ok] wrote APK: ${outFile} (${outApk.length} bytes, old ${apkBuf.length}); resources.arsc ${arscOld.length} -> ${arscNew.length}`);
    }
    return;
  }
  if (cmd === 'verify') {
    const [file, ...rest] = args;
    let newPkg = null, newPkgExpect = null; const expects = []; const absents = [];
    for (let i = 0; i < rest.length; i++) {
      const a = rest[i];
      if (a === '--pkg') newPkgExpect = rest[++i];
      else if (a === '--expect') { const s = rest[++i]; const k = s.indexOf('=>'); expects.push([s.slice(0, k), s.slice(k + 2)]); }
      else if (a === '--absent') absents.push(rest[++i]);
      else fail('unknown arg ' + a);
    }
    const buf = fs.readFileSync(file);
    const arsc = buf.readUInt32LE(0) === SIG_LOCAL ? getArscFromApk(buf).data : buf;
    const info = parseArsc(arsc);
    let ok = true;
    console.log(`arsc size=${info.size} packages=${info.packages.map(p => p.name).join(',')} strings=${info.pool.stringCount}`);
    if (newPkgExpect) {
      for (const p of info.packages) if (p.name !== newPkgExpect) { ok = false; console.log(`FAIL package name ${p.name} != ${newPkgExpect}`); }
    }
    for (const [o, n] of expects) {
      const co = info.pool.strings.filter(s => s === o).length;
      const cn = info.pool.strings.filter(s => s === n).length;
      const valid = co === 0 && cn > 0;
      if (!valid) ok = false;
      console.log(`${valid ? 'ok  ' : 'FAIL'} expect ${JSON.stringify(o)} -> ${JSON.stringify(n)} (old count=${co}, new count=${cn})`);
    }
    for (const s of absents) {
      const c = info.pool.strings.filter(x => x === s).length;
      if (c) { ok = false; console.log(`FAIL absent ${JSON.stringify(s)} still count=${c}`); } else console.log(`ok   absent ${JSON.stringify(s)}`);
    }
    void newPkg;
    process.exit(ok ? 0 : 2);
  }
  fail('unknown command ' + cmd);
}

main().catch(err => fail(err && err.stack || String(err)));
