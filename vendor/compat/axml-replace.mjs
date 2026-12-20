// axml-replace.mjs — in-place string-pool value replacement for an APK's AndroidManifest.xml.
// Keeps string count/order/indices intact (only re-encodes the string data + offsets), so all AXML
// references, the resource map and attribute indices stay valid. Only use for pool entries that are
// referenced exclusively by attributes where the new value is intended (tool verifies attr names).
//
// Usage:
//   node axml-replace.mjs dump <apk>
//   node axml-replace.mjs patch <inApk> <outApk> --replace "<old>=><new>" [--replace ...] [--allow scheme,path,label]
//
// Default --allow = package,authorities,scheme,path,label,host (attribute names whose string values may be replaced).
// Every --replace target must exist in the pool, and every reference to it must be via an allowed attribute.
import fs from 'node:fs';
import zlib from 'node:zlib';

const SIG_LOCAL = 0x04034b50, SIG_CD = 0x02014b50, SIG_EOCD = 0x06054b50;
function fail(m) { console.error('ERROR: ' + m); process.exit(1); }

// ---------- zip helpers
function readZipEntries(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) if (buf.readUInt32LE(i) === SIG_EOCD) { eocd = i; break; }
  if (eocd < 0) throw new Error('EOCD not found');
  const count = buf.readUInt16LE(eocd + 10), cdOffset = buf.readUInt32LE(eocd + 16);
  const entries = []; let p = cdOffset;
  for (let i = 0; i < count; i++) {
    if (buf.readUInt32LE(p) !== SIG_CD) throw new Error('bad CD');
    const method = buf.readUInt16LE(p + 10), crc = buf.readUInt32LE(p + 16), compSize = buf.readUInt32LE(p + 20), uncompSize = buf.readUInt32LE(p + 24);
    const nameLen = buf.readUInt16LE(p + 28), extraLen = buf.readUInt16LE(p + 30), commentLen = buf.readUInt16LE(p + 32), lho = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
    if (buf.readUInt32LE(lho) !== SIG_LOCAL) throw new Error('bad local header for ' + name);
    const lFlags = buf.readUInt16LE(lho + 6), lTime = buf.readUInt16LE(lho + 10), lDate = buf.readUInt16LE(lho + 12);
    const lNameLen = buf.readUInt16LE(lho + 26), lExtraLen = buf.readUInt16LE(lho + 28);
    const dataStart = lho + 30 + lNameLen + lExtraLen;
    let descLen = 0;
    if (lFlags & 8) descLen = (dataStart + compSize + 16 <= buf.length && buf.readUInt32LE(dataStart + compSize) === 0x08074b50) ? 16 : 12;
    entries.push({ name, method, crc, compSize, uncompSize, lho, lFlags, lTime, lDate, lNameLen, lExtraLen, dataStart, descLen, cdPos: p, cdLen: 46 + nameLen + extraLen + commentLen });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}
function readEntry(buf, e) {
  const raw = buf.subarray(e.dataStart, e.dataStart + e.compSize);
  return e.method === 0 ? Buffer.from(raw) : zlib.inflateRawSync(raw);
}
let _ct = null;
function crc32(buf) { if (!_ct) { _ct = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; _ct[n] = c >>> 0; } } let c = 0xffffffff; for (let i = 0; i < buf.length; i++) c = _ct[(c ^ buf[i]) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }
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
    const crc = crc32(data);
    const nameExtra = src.subarray(e.lho + 30, e.lho + 30 + e.lNameLen + e.lExtraLen);
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(SIG_LOCAL, 0); lh.writeUInt16LE(20, 4); lh.writeUInt16LE(e.lFlags & ~8, 6); lh.writeUInt16LE(method, 8); lh.writeUInt16LE(e.lTime, 10); lh.writeUInt16LE(e.lDate, 12);
    lh.writeUInt32LE(crc, 14); lh.writeUInt32LE(comp.length, 18); lh.writeUInt32LE(data.length, 22); lh.writeUInt16LE(e.lNameLen, 26); lh.writeUInt16LE(e.lExtraLen, 28);
    metas.push({ e, offset: outLen, flags: e.lFlags & ~8, method, crc, compSize: comp.length, uncompSize: data.length });
    outParts.push(lh, nameExtra, comp); outLen += 30 + nameExtra.length + comp.length;
  }
  const cdOffset = outLen; const cdParts = []; let cdLen = 0;
  for (const m of metas) {
    const e = m.e; const cd = Buffer.from(src.subarray(e.cdPos, e.cdPos + e.cdLen));
    cd.writeUInt16LE(m.flags, 8); cd.writeUInt16LE(m.method, 10); cd.writeUInt32LE(m.crc, 16); cd.writeUInt32LE(m.compSize, 20); cd.writeUInt32LE(m.uncompSize, 24); cd.writeUInt32LE(m.offset, 42);
    cdParts.push(cd); cdLen += cd.length;
  }
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(SIG_EOCD, 0); eocd.writeUInt16LE(0, 4); eocd.writeUInt16LE(0, 6); eocd.writeUInt16LE(metas.length, 8); eocd.writeUInt16LE(metas.length, 10); eocd.writeUInt32LE(cdLen, 12); eocd.writeUInt32LE(cdOffset, 16); eocd.writeUInt16LE(0, 20);
  return Buffer.concat([...outParts, ...cdParts, eocd]);
}

// ---------- axml
function parseAxml(buf) {
  if (buf.readUInt16LE(0) !== 0x0003) throw new Error('not AXML');
  const headerSize = buf.readUInt16LE(2);
  const pos = headerSize;
  if (buf.readUInt16LE(pos) !== 0x0001) throw new Error('first chunk not string pool');
  const hs = buf.readUInt16LE(pos + 2), size = buf.readUInt32LE(pos + 4), count = buf.readUInt32LE(pos + 8), styleCount = buf.readUInt32LE(pos + 12);
  const flags = buf.readUInt32LE(pos + 16), stringsStart = buf.readUInt32LE(pos + 20), stylesStart = buf.readUInt32LE(pos + 24);
  const utf8 = !!(flags & 0x100);
  const offsets = []; for (let i = 0; i < count; i++) offsets.push(buf.readUInt32LE(pos + hs + i * 4));
  const dataStart = pos + stringsStart, dataEnd = stylesStart ? pos + stylesStart : pos + size;
  const strings = [], raw = [];
  for (let i = 0; i < count; i++) {
    const from = dataStart + offsets[i], to = i + 1 < count ? dataStart + offsets[i + 1] : dataEnd;
    raw.push(Buffer.from(buf.subarray(from, to)));
    strings.push(decodeStr(buf, bg(dataStart, offsets[i], utf8), utf8));
  }
  if (styleCount !== 0) throw new Error('styleCount != 0 not supported in AXML pool');
  return { buf, pool: { pos, hs, size, count, styleCount, flags, utf8, offsets, strings, raw }, chunksStart: pos + size };
}
function bg(dataStart, off, utf8) { return { dataStart, off, utf8 }; }
function decodeStr(buf, { dataStart, off, utf8 }) {
  let p = dataStart + off;
  if (utf8) {
    let u16 = buf[p++]; if (u16 & 0x80) { u16 = ((u16 & 0x7f) << 8) | buf[p++]; }
    let len = buf[p++]; if (len & 0x80) { len = ((len & 0x7f) << 8) | buf[p++]; }
    return buf.toString('utf8', p, p + len);
  }
  let len = buf.readUInt16LE(p); p += 2;
  if (len & 0x8000) { len = ((len & 0x7fff) << 16) | buf.readUInt16LE(p); p += 2; }
  return buf.toString('utf16le', p, p + len * 2);
}
function encStr(str, utf8) {
  if (utf8) {
    const bytes = Buffer.from(str, 'utf8'); const u16 = str.length; const h = [];
    if (u16 > 0x7f) h.push(0x80 | (u16 >> 8), u16 & 0xff); else h.push(u16);
    if (bytes.length > 0x7f) h.push(0x80 | (bytes.length >> 8), bytes.length & 0xff); else h.push(bytes.length);
    return Buffer.concat([Buffer.from(h), bytes, Buffer.from([0])]);
  }
  const len = str.length; const h = [];
  if (len > 0x7fff) h.push(0x80 | (len >> 24), (len >> 16) & 0xff, (len >> 8) & 0xff, len & 0xff); else h.push(len & 0xff, (len >> 8) & 0xff);
  return Buffer.concat([Buffer.from(h), Buffer.from(str, 'utf16le'), Buffer.from([0, 0])]);
}
// Walk START_ELEMENT chunks; returns list of {attrName, valueIdx, rawIdx, dt}
function collectAttrStringUses(buf, pool, start, end) {
  const uses = [];
  let p = start;
  while (p + 8 <= end) {
    const type = buf.readUInt16LE(p), hs = buf.readUInt16LE(p + 2), size = buf.readUInt32LE(p + 4);
    if (size <= 0) throw new Error('bad chunk size at ' + p);
    if (type === 0x0102) {
      const attrStart = buf.readUInt16LE(p + 24), attrSize = buf.readUInt16LE(p + 26), attrCount = buf.readUInt16LE(p + 28);
      for (let a = 0; a < attrCount; a++) {
        const ap = p + 16 + attrStart + a * attrSize;
        const nameIdx = buf.readUInt32LE(ap + 4), rawVal = buf.readUInt32LE(ap + 8), dt = buf.readUInt8(ap + 15), data = buf.readUInt32LE(ap + 16);
        const attrName = pool.strings[nameIdx];
        if (dt === 3) uses.push({ attrName, valueIdx: data, rawVal });
        if (rawVal !== 0xffffffff && rawVal !== data) uses.push({ attrName, valueIdx: rawVal, rawVal }); // raw reference to string
      }
    }
    p += size;
  }
  return uses;
}
function patchAxml(axml, replacements, allowAttrs) {
  const { buf, pool, chunksStart } = parseAxml(axml);
  const newRaw = pool.raw.map(b => Buffer.from(b));
  const changed = new Map();
  for (const [o, n] of replacements) {
    const idxs = [];
    pool.strings.forEach((s, i) => { if (s === o) idxs.push(i); });
    if (idxs.length !== 1) throw new Error(`string ${JSON.stringify(o)} found ${idxs.length} times in pool (expected exactly 1)`);
    const idx = idxs[0];
    // verify usages: every attribute referencing idx must be allowed, and typed string values must reference it directly
    const uses = collectAttrStringUses(buf, pool, chunksStart, buf.length);
    const refs = uses.filter(u => u.valueIdx === idx || u.rawVal === idx);
    if (refs.length === 0) throw new Error(`string ${JSON.stringify(o)} has no attribute references`);
    for (const r of refs) if (!allowAttrs.has(r.attrName)) throw new Error(`string ${JSON.stringify(o)} referenced by disallowed attribute <${r.attrName}>`);
    newRaw[idx] = encStr(n, pool.utf8);
    changed.set(idx, [o, n, [...new Set(refs.map(r => r.attrName))]]);
  }
  // rebuild pool chunk
  const hs = 28;
  const stringsStart = hs + pool.count * 4;
  let dataLen = 0; const offs = [];
  for (const b of newRaw) { offs.push(dataLen); dataLen += b.length; }
  const total0 = stringsStart + dataLen; const pad = (4 - (total0 % 4)) % 4; const size = total0 + pad;
  const outPool = Buffer.alloc(size);
  outPool.writeUInt16LE(0x0001, 0); outPool.writeUInt16LE(hs, 2); outPool.writeUInt32LE(size, 4); outPool.writeUInt32LE(pool.count, 8); outPool.writeUInt32LE(0, 12);
  outPool.writeUInt32LE(pool.flags & ~0x1, 16); // clear sorted flag
  outPool.writeUInt32LE(stringsStart, 20); outPool.writeUInt32LE(0, 24);
  for (let i = 0; i < pool.count; i++) outPool.writeUInt32LE(offs[i], hs + i * 4);
  let p = stringsStart; for (const b of newRaw) { b.copy(outPool, p); p += b.length; }
  const out = Buffer.concat([buf.subarray(0, pool.pos), outPool, buf.subarray(pool.pos + pool.size)]);
  out.writeUInt32LE(out.length, 4);
  return { out, changed };
}

// ---------- CLI
const args = process.argv.slice(2);
const cmd = args[0];
if (cmd === 'dump') {
  const buf = fs.readFileSync(args[1]);
  const entries = readZipEntries(buf);
  const e = entries.find(x => x.name === 'AndroidManifest.xml');
  const axml = readEntry(buf, e);
  const { pool, chunksStart } = parseAxml(axml);
  const uses = collectAttrStringUses(axml, pool, chunksStart, axml.length);
  console.log(`axml=${axml.length} strings=${pool.count} utf8=${pool.utf8} flags=0x${pool.flags.toString(16)}`);
  for (const [o, n] of collectReplacements(args.slice(2))) {
    const idx = pool.strings.indexOf(o);
    if (idx < 0) { console.log(`NOT FOUND: ${JSON.stringify(o)}`); continue; }
    const refs = uses.filter(u => u.valueIdx === idx || u.rawVal === idx);
    console.log(`idx=${idx} ${JSON.stringify(o)} -> ${JSON.stringify(n)}; refs=${refs.length} attrs=[${[...new Set(refs.map(r => r.attrName))].join(',')}]`);
  }
} else if (cmd === 'patch') {
  const [, inFile, outFile, ...rest] = args;
  if (!inFile || !outFile) fail('patch <inApk> <outApk> --replace "old=>new" [...] [--allow a,b]');
  let allow = new Set(['package', 'authorities', 'scheme', 'path', 'label', 'host']);
  const reps = [];
  for (let i = 0; i < rest.length; i++) {
    if (rest[i] === '--replace') { const s = rest[++i]; const k = s.indexOf('=>'); if (k < 0) fail('bad --replace ' + s); reps.push([s.slice(0, k), s.slice(k + 2)]); }
    else if (rest[i] === '--allow') allow = new Set(rest[++i].split(','));
    else fail('unknown arg ' + rest[i]);
  }
  const apk = fs.readFileSync(inFile);
  const entries = readZipEntries(apk);
  const e = entries.find(x => x.name === 'AndroidManifest.xml');
  if (!e) fail('AndroidManifest.xml not found');
  const axml = readEntry(apk, e);
  const { out, changed } = patchAxml(axml, reps, allow);
  for (const [idx, [o, n, attrs]] of changed) console.log(`[ok] str[${idx}] ${JSON.stringify(o)} -> ${JSON.stringify(n)} (attrs: ${attrs.join(',')})`);
  const outApk = rewriteZip(apk, new Map([['AndroidManifest.xml', { data: out, method: e.method }]]));
  fs.writeFileSync(outFile, outApk);
  console.log(`[ok] wrote ${outFile} (${outApk.length} bytes, AXML ${axml.length} -> ${out.length})`);
} else fail('usage: dump <apk> <old=>new>... | patch <inApk> <outApk> --replace "old=>new"...');

function collectReplacements(list) {
  const r = [];
  for (const s of list) { const k = s.indexOf('=>'); if (k >= 0) r.push([s.slice(0, k), s.slice(k + 2)]); }
  return r;
}
