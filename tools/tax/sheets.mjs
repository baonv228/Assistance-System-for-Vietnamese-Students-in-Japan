// Readers for the two official spreadsheet formats of the 国税庁 tax tables, written with Node's own modules only
// (no npm package): .xlsx (a zip of XML, read with zlib) and .xls (BIFF8 inside an OLE2 compound file).
// Both return the same grid: Map<row, Map<col, number | string>> (0-based row and column), plus a few facts
// (sheet names, number of formulas) for the report.

import { readFileSync } from 'node:fs';
import { inflateRawSync } from 'node:zlib';

/** Reads every worksheet of an .xlsx or .xls file. */
export function readWorkbook(path) {
  const buf = readFileSync(path);
  if (buf.subarray(0, 4).equals(Buffer.from([0x50, 0x4b, 0x03, 0x04]))) return readXlsx(buf);
  if (buf.subarray(0, 8).equals(Buffer.from([0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1]))) return readXls(buf);
  throw new Error(`${path}: neither an .xlsx (zip) nor an .xls (OLE2) file`);
}

// ---------------------------------------------------------------- xlsx

/** Entries of a zip archive (central directory), each with a `read()` that inflates it. */
export function unzip(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('zip: end of central directory not found');
  const count = buf.readUInt16LE(eocd + 10);
  let p = buf.readUInt32LE(eocd + 16);
  const entries = new Map();
  for (let k = 0; k < count; k++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error('zip: bad central directory entry');
    const method = buf.readUInt16LE(p + 10);
    const csize = buf.readUInt32LE(p + 20);
    const usize = buf.readUInt32LE(p + 24);
    const nlen = buf.readUInt16LE(p + 28);
    const elen = buf.readUInt16LE(p + 30);
    const clen = buf.readUInt16LE(p + 32);
    const local = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nlen);
    entries.set(name, {
      read() {
        if (buf.readUInt32LE(local) !== 0x04034b50) throw new Error(`zip: bad local header for ${name}`);
        const start = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28);
        const data = buf.subarray(start, start + csize);
        const out = method === 0 ? Buffer.from(data) : method === 8 ? inflateRawSync(data) : null;
        if (!out) throw new Error(`zip: compression method ${method} of ${name} not supported`);
        if (out.length !== usize) throw new Error(`zip: ${name} inflated to ${out.length} bytes, expected ${usize}`);
        return out;
      },
    });
    p += 46 + nlen + elen + clen;
  }
  return entries;
}

const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
function xmlText(s) {
  return s.replace(/&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos);/g, (m, e) =>
    e[0] === '#' ? String.fromCodePoint(e[1] === 'x' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10)) : ENTITIES[e]);
}

/** Visible text of an <si> or <is>: its runs, without the phonetic guide (<rPh>, the furigana). */
function richText(xml) {
  const plain = xml.replace(/<rPh\b[\s\S]*?<\/rPh>/g, '').replace(/<phoneticPr\b[^>]*\/>/g, '');
  return [...plain.matchAll(/<t(?:\s[^>]*)?>([\s\S]*?)<\/t>/g)].map((m) => xmlText(m[1])).join('');
}

function colIndex(ref) {
  const letters = /^([A-Z]+)\d+$/.exec(ref)[1];
  let n = 0;
  for (const ch of letters) n = n * 26 + (ch.charCodeAt(0) - 64);
  return n - 1;
}

function readXlsx(buf) {
  const zip = unzip(buf);
  const ss = zip.has('xl/sharedStrings.xml')
    ? [...zip.get('xl/sharedStrings.xml').read().toString('utf8').matchAll(/<si>([\s\S]*?)<\/si>/g)].map((m) => richText(m[1]))
    : [];
  const sheets = [];
  const workbook = zip.get('xl/workbook.xml').read().toString('utf8');
  const rels = zip.get('xl/_rels/workbook.xml.rels').read().toString('utf8');
  for (const m of workbook.matchAll(/<sheet\b[^>]*\bname="([^"]*)"[^>]*\br:id="([^"]*)"/g)) {
    const target = new RegExp(`<Relationship\\b[^>]*\\bId="${m[2]}"[^>]*\\bTarget="([^"]*)"`).exec(rels)
      ?? new RegExp(`<Relationship\\b[^>]*\\bTarget="([^"]*)"[^>]*\\bId="${m[2]}"`).exec(rels);
    const path = target[1].startsWith('/') ? target[1].slice(1) : `xl/${target[1]}`;
    const xml = zip.get(path).read().toString('utf8');
    const grid = new Map();
    let formulas = 0;
    for (const c of xml.matchAll(/<c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)) {
      const attrs = c[1];
      const body = c[2] ?? '';
      const ref = /\br="([A-Z]+\d+)"/.exec(attrs)[1];
      const type = /\bt="([^"]*)"/.exec(attrs)?.[1];
      if (/<f[\s>]/.test(body)) formulas++;
      let value;
      if (type === 'inlineStr') value = richText(/<is>([\s\S]*?)<\/is>/.exec(body)?.[1] ?? '');
      else {
        const v = /<v>([\s\S]*?)<\/v>/.exec(body)?.[1];
        if (v === undefined) continue;
        if (type === 's') value = ss[Number(v)];
        else if (type === 'str' || type === 'e') value = xmlText(v);
        else if (type === 'b') value = v === '1';
        else value = Number(v);
      }
      const row = Number(/\d+$/.exec(ref)[0]) - 1;
      if (!grid.has(row)) grid.set(row, new Map());
      grid.get(row).set(colIndex(ref), value);
    }
    sheets.push({ name: m[1], grid, formulas });
  }
  return { format: 'xlsx', sheets };
}

// ---------------------------------------------------------------- xls (OLE2 + BIFF8)

const FREE = 0xfffffffa; // sector numbers from here up are markers (end of chain, free, FAT, DIFAT)

/** The bytes of one stream of an OLE2 compound file. */
export function cfbStream(buf, wanted) {
  const secSize = 1 << buf.readUInt16LE(0x1e);
  const miniSize = 1 << buf.readUInt16LE(0x20);
  const nFat = buf.readUInt32LE(0x2c);
  const dirStart = buf.readUInt32LE(0x30);
  const miniCutoff = buf.readUInt32LE(0x38);
  const miniFatStart = buf.readUInt32LE(0x3c);
  const sector = (s) => {
    const off = (s + 1) * secSize;
    if (off + secSize > buf.length) throw new Error(`xls: sector ${s} past the end of the file`);
    return buf.subarray(off, off + secSize);
  };
  const fatSectors = [];
  for (let i = 0; i < 109; i++) {
    const s = buf.readUInt32LE(0x4c + 4 * i);
    if (s < FREE) fatSectors.push(s);
  }
  for (let d = buf.readUInt32LE(0x44), k = 0; d < FREE && k < buf.readUInt32LE(0x48); k++) {
    const sec = sector(d);
    for (let i = 0; i < secSize / 4 - 1; i++) {
      const s = sec.readUInt32LE(4 * i);
      if (s < FREE) fatSectors.push(s);
    }
    d = sec.readUInt32LE(secSize - 4);
  }
  if (fatSectors.length < nFat) throw new Error('xls: FAT sectors missing');
  const fat = [];
  for (const s of fatSectors.slice(0, nFat)) {
    const sec = sector(s);
    for (let i = 0; i < secSize / 4; i++) fat.push(sec.readUInt32LE(4 * i));
  }
  const chain = (table, start) => {
    const out = [];
    const seen = new Set();
    for (let s = start; s < FREE; s = table[s]) {
      if (seen.has(s) || s >= table.length) throw new Error('xls: broken sector chain');
      seen.add(s);
      out.push(s);
    }
    return out;
  };
  const dir = Buffer.concat(chain(fat, dirStart).map(sector));
  const entries = [];
  for (let off = 0; off + 128 <= dir.length; off += 128) {
    const nameLen = dir.readUInt16LE(off + 0x40);
    entries.push({
      name: nameLen >= 2 ? dir.toString('utf16le', off, off + nameLen - 2) : '',
      type: dir[off + 0x42],
      start: dir.readUInt32LE(off + 0x74),
      size: dir.readUInt32LE(off + 0x78),
    });
  }
  const entry = entries.find((e) => e.type === 2 && e.name === wanted);
  if (!entry) throw new Error(`xls: no stream "${wanted}"`);
  if (entry.size >= miniCutoff) return Buffer.concat(chain(fat, entry.start).map(sector)).subarray(0, entry.size);
  const root = entries[0];
  const miniStream = Buffer.concat(chain(fat, root.start).map(sector));
  const miniFat = [];
  for (const s of chain(fat, miniFatStart)) {
    const sec = sector(s);
    for (let i = 0; i < secSize / 4; i++) miniFat.push(sec.readUInt32LE(4 * i));
  }
  return Buffer.concat(chain(miniFat, entry.start).map((s) => miniStream.subarray(s * miniSize, (s + 1) * miniSize)))
    .subarray(0, entry.size);
}

/** Reads bytes over a record and its CONTINUE records as one stream, as the SST needs. */
class Segments {
  constructor(segs) { this.segs = segs; this.i = 0; this.off = 0; }
  #next() {
    while (this.i < this.segs.length && this.off >= this.segs[this.i].length) { this.i++; this.off = 0; }
    if (this.i >= this.segs.length) throw new Error('xls: SST runs past its records');
  }
  u8() { this.#next(); return this.segs[this.i][this.off++]; }
  u16() { return this.u8() | (this.u8() << 8); }
  u32() { return this.u16() + this.u16() * 65536; }
  skip(n) {
    while (n > 0) { this.#next(); const take = Math.min(n, this.segs[this.i].length - this.off); this.off += take; n -= take; }
  }
  /** Characters of a string; at a record boundary inside them the next record starts with a new high-byte flag. */
  chars(cch, high) {
    let s = '';
    while (cch > 0) {
      if (this.off >= this.segs[this.i].length) {
        this.i++; this.off = 0;
        if (this.i >= this.segs.length) throw new Error('xls: string runs past the SST');
        high = this.segs[this.i][this.off++] & 1;
      }
      const seg = this.segs[this.i];
      const take = Math.min(cch, high ? (seg.length - this.off) >> 1 : seg.length - this.off);
      if (take <= 0) throw new Error('xls: malformed string');
      s += high ? seg.toString('utf16le', this.off, this.off + 2 * take) : seg.toString('latin1', this.off, this.off + take);
      this.off += high ? 2 * take : take;
      cch -= take;
    }
    return s;
  }
}

function rkValue(rk) {
  let n;
  if (rk & 2) n = rk >> 2;
  else {
    const b = Buffer.alloc(8);
    b.writeUInt32LE(((rk & 0xfffffffc) >>> 0), 4);
    n = b.readDoubleLE(0);
  }
  return rk & 1 ? n / 100 : n;
}

function readXls(buf) {
  let stream;
  try { stream = cfbStream(buf, 'Workbook'); } catch { stream = cfbStream(buf, 'Book'); }
  const records = [];
  for (let p = 0; p + 4 <= stream.length;) {
    const type = stream.readUInt16LE(p);
    const len = stream.readUInt16LE(p + 2);
    records.push({ type, data: stream.subarray(p + 4, p + 4 + len), offset: p });
    p += 4 + len;
  }
  const bof = records[0];
  if (bof?.type !== 0x0809 || bof.data.readUInt16LE(0) !== 0x0600) throw new Error('xls: not a BIFF8 workbook');
  // Workbook globals: sheet list and shared strings.
  const bounds = [];
  let sst = [];
  for (let i = 1; i < records.length && records[i].type !== 0x000a; i++) {
    const r = records[i];
    if (r.type === 0x0085) {
      const cch = r.data[6];
      const high = r.data[7] & 1;
      const name = high ? r.data.toString('utf16le', 8, 8 + 2 * cch) : r.data.toString('latin1', 8, 8 + cch);
      bounds.push({ offset: r.data.readUInt32LE(0), kind: r.data[5], name });
    } else if (r.type === 0x00fc) {
      const segs = [r.data];
      for (let j = i + 1; j < records.length && records[j].type === 0x003c; j++) segs.push(records[j].data);
      const rd = new Segments(segs);
      rd.skip(4);
      const unique = rd.u32();
      sst = [];
      for (let k = 0; k < unique; k++) {
        const cch = rd.u16();
        const flags = rd.u8();
        const runs = flags & 8 ? rd.u16() : 0;
        const ext = flags & 4 ? rd.u32() : 0;
        sst.push(rd.chars(cch, flags & 1));
        rd.skip(4 * runs);
        rd.skip(ext);
      }
    }
  }
  const sheets = [];
  for (const b of bounds.filter((x) => x.kind === 0)) {
    let i = records.findIndex((r) => r.offset === b.offset);
    if (i < 0 || records[i].type !== 0x0809) throw new Error(`xls: sheet ${b.name} has no BOF`);
    const grid = new Map();
    let formulas = 0;
    const put = (row, col, value) => {
      if (!grid.has(row)) grid.set(row, new Map());
      grid.get(row).set(col, value);
    };
    for (i++; i < records.length && records[i].type !== 0x000a; i++) {
      const { type, data } = records[i];
      if (type === 0x00fd) put(data.readUInt16LE(0), data.readUInt16LE(2), sst[data.readUInt32LE(6)]);
      else if (type === 0x0203) put(data.readUInt16LE(0), data.readUInt16LE(2), data.readDoubleLE(6));
      else if (type === 0x027e) put(data.readUInt16LE(0), data.readUInt16LE(2), rkValue(data.readUInt32LE(6)));
      else if (type === 0x00bd) {
        const row = data.readUInt16LE(0);
        const first = data.readUInt16LE(2);
        const n = (data.length - 6) / 6;
        for (let k = 0; k < n; k++) put(row, first + k, rkValue(data.readUInt32LE(4 + 6 * k + 2)));
      } else if (type === 0x0006) {
        formulas++;
        const special = data.readUInt16LE(12) === 0xffff;
        put(data.readUInt16LE(0), data.readUInt16LE(2), special ? { formula: true } : data.readDoubleLE(6));
      } else if (type === 0x0204) {
        const cch = data.readUInt16LE(6);
        const high = data[8] & 1;
        put(data.readUInt16LE(0), data.readUInt16LE(2),
          high ? data.toString('utf16le', 9, 9 + 2 * cch) : data.toString('latin1', 9, 9 + cch));
      }
    }
    sheets.push({ name: b.name, grid, formulas });
  }
  return { format: 'xls', sheets };
}
