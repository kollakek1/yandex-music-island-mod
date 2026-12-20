// Read-only helper: dumps AXML string pool entries + attribute usages for an APK's AndroidManifest.xml.
// Usage: node dump-axml-strings.mjs <apk> [regexFilter]
import fs from 'node:fs';
import zlib from 'node:zlib';

const apkPath = process.argv[2];
const filter = process.argv[3] ? new RegExp(process.argv[3]) : null;
const buf = fs.readFileSync(apkPath);

function findEntry(name) {
  // Scan local file headers (works for zip without data descriptors on the entry).
  let off = 0;
  while (off + 30 <= buf.length && buf.readUInt32LE(off) === 0x04034b50) {
    const flags = buf.readUInt16LE(off + 6);
    const method = buf.readUInt16LE(off + 8);
    const comp = buf.readUInt32LE(off + 18);
    const nlen = buf.readUInt16LE(off + 26);
    const elen = buf.readUInt16LE(off + 28);
    const n = buf.toString('utf8', off + 30, off + 30 + nlen);
    const dataOff = off + 30 + nlen + elen;
    if (n === name) {
      const raw = buf.subarray(dataOff, dataOff + comp);
      return method === 8 ? zlib.inflateRawSync(raw) : Buffer.from(raw);
    }
    off = dataOff + comp + ((flags & 8) ? 16 : 0);
  }
  throw new Error('entry not found: ' + name);
}

const b = findEntry('AndroidManifest.xml');
if (b.readUInt16LE(0) !== 0x0003) throw new Error('not AXML');
const fileSize = b.readUInt32LE(4);
let pos = b.readUInt16LE(2);
const spType = b.readUInt16LE(pos);
if (spType !== 0x0001) throw new Error('first chunk is not string pool');
const spHeaderSize = b.readUInt16LE(pos + 2);
const spSize = b.readUInt32LE(pos + 4);
const count = b.readUInt32LE(pos + 8);
const styleCount = b.readUInt32LE(pos + 12);
const flags = b.readUInt32LE(pos + 16);
const stringsStart = b.readUInt32LE(pos + 20);
const stylesStart = b.readUInt32LE(pos + 24);
const utf8 = !!(flags & 0x100);
const offsets = [];
for (let i = 0; i < count; i++) offsets.push(b.readUInt32LE(pos + spHeaderSize + i * 4));
function decode(i) {
  let p = pos + stringsStart + offsets[i];
  if (utf8) {
    // u16 length (1 or 2 bytes)
    let u16 = b[p++]; if (u16 & 0x80) p++;
    let len = b[p++]; if (len & 0x80) len = ((len & 0x7f) << 8) | b[p++];
    return b.toString('utf8', p, p + len);
  }
  let len = b.readUInt16LE(p); p += 2; if (len & 0x8000) { len = ((len & 0x7fff) << 16) | b.readUInt16LE(p); p += 2; }
  return b.toString('utf16le', p, p + len * 2);
}
const strings = [];
for (let i = 0; i < count; i++) strings.push(decode(i));
console.log(`file=${apkPath} axmlSize=${fileSize} strings=${count} styles=${styleCount} flags=0x${flags.toString(16)} utf8=${utf8} spSize=${spSize}`);
const idxByString = new Map();
for (let i = 0; i < count; i++) {
  if (!idxByString.has(strings[i])) idxByString.set(strings[i], []);
  idxByString.get(strings[i]).push(i);
}
// walk chunks after string pool
const usages = new Map(); // string index -> array of "elem@attr" / "elem@name"
let p = pos + spSize;
let elem = '(root)';
while (p + 8 <= b.length) {
  const type = b.readUInt16LE(p);
  const hs = b.readUInt16LE(p + 2);
  const size = b.readUInt32LE(p + 4);
  if (type === 0x0102) {
    const nameIdx = b.readUInt32LE(p + 20);
    const attrStart = b.readUInt16LE(p + 24);
    const attrSize = b.readUInt16LE(p + 26);
    const attrCount = b.readUInt16LE(p + 28);
    elem = strings[nameIdx];
    for (let a = 0; a < attrCount; a++) {
      const ap = p + 16 + attrStart + a * attrSize;
      const aname = strings[b.readUInt32LE(ap + 4)];
      const raw = b.readUInt32LE(ap + 8);
      const dt = b.readUInt8(ap + 15);
      const data = b.readUInt32LE(ap + 16);
      const key = dt === 3 ? data : (raw !== 0xffffffff ? raw : -1);
      if (key >= 0) {
        if (!usages.has(key)) usages.set(key, []);
        usages.get(key).push(`${elem}@${aname}${dt === 3 ? '' : '(raw)'}`);
      }
    }
  }
  p += size;
}
const keys = new Set();
for (const [s, idxs] of idxByString) {
  if (filter ? filter.test(s) : true) {
    for (const i of idxs) keys.add(i);
    console.log(`str[${idxs.join(',')}] = ${JSON.stringify(s)}`);
    for (const i of idxs) {
      const u = usages.get(i) || [];
      const uniq = [...new Set(u)];
      console.log(`    used by (${u.length}): ${uniq.slice(0, 12).join(' | ')}${uniq.length > 12 ? ' ...' : ''}`);
    }
  }
}
if (process.argv[4] === '--all-usages') {
  for (const [k, v] of [...usages.entries()].sort((a, b) => a[0] - b[0])) {
    console.log(`usage idx=${k} str=${JSON.stringify(strings[k])} count=${v.length} :: ${[...new Set(v)].join(' | ')}`);
  }
}
