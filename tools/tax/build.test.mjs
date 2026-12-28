// node --test tools/tax/build.test.mjs : the pure parts of the tax-table generator, on small made-up inputs
// (the official files are not in the repository). No npm package.

import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { deflateRawSync } from 'node:zlib';
import { readWorkbook } from './sheets.mjs';
import {
  checkContractValues, checkTable, crossCheck, formatTable, mergePages, per100000, rowsFromPdfText, squash, tableFromGrid,
} from './table.mjs';

// ---------------------------------------------------------------- helpers

/** A grid as the readers return it, from rows of [row, {col: value}]. */
function grid(rows) {
  return new Map(rows.map(([r, cells]) => [r, new Map(Object.entries(cells).map(([c, v]) => [Number(c), v]))]));
}

/** Header rows like the official sheets (以上/未満 in B/C, 0人…7人 in D…K, 乙 in L), then the given data rows. */
function officialGrid(dataRows, { swap = false } = {}) {
  const kouCols = swap ? [4, 3, 5, 6, 7, 8, 9, 10] : [3, 4, 5, 6, 7, 8, 9, 10];
  const head = {};
  kouCols.forEach((c, n) => { head[c] = `${n}  人`; });
  const rows = [
    [0, { 1: '給与所得の源泉徴収税額表（令和８年分）' }],
    [2, { 3: '甲', 11: '　' }],
    [3, { 11: '乙' }],
    [4, head],
    [5, { 1: '以  上', 2: '未  満' }],
    [7, { 1: 105000, 2: '円未満', 3: 0, 4: 0, 5: 0, 6: 0, 7: 0, 8: 0, 9: 0, 10: 0,
      11: 'その月の社会保険料等控除後の給与等の金額の3.063％に相当する金額' }],
  ];
  dataRows.forEach((d, i) => {
    const cells = { 0: i + 1 };
    if (d[0] === '740,000円') cells[1] = d[0];
    else { cells[1] = d[0]; cells[2] = d[1]; }
    const values = d.slice(2);
    [...kouCols, 11].forEach((c, k) => { cells[c] = values[k]; });
    rows.push([9 + i, cells]);
  });
  return grid(rows);
}

const R1 = [105000, 107000, 170, 0, 0, 0, 0, 0, 0, 0, 3800];
const R2 = [107000, 109000, 280, 0, 0, 0, 0, 0, 0, 0, 3800];
const LAST = [740000, 740001, 71680, 65210, 58750, 52290, 45810, 39350, 32890, 26410, 259200];

const pdfLine = (r) => r.slice(0, 2).concat(r.slice(2)).map((n) => n.toLocaleString('en-US')).join(' ');
const pdfLast = (r) => `740,000円 ${r.slice(2).map((n) => n.toLocaleString('en-US')).join(' ')}`;

function extraction(lines, page = 1) {
  return mergePages([rowsFromPdfText(lines.join('\n'), page)]);
}

function sheetOf(rows) {
  const t = tableFromGrid(officialGrid(rows.map((r) => (r[0] === 740000 && r[1] === 740001 ? ['740,000円', null, ...r.slice(2)] : r))));
  assert.deepEqual(t.errors, []);
  return t;
}

const META = {
  format: 1, taxYear: 2026, version: '2026.1', titleJa: 't', labelVi: 'l', surtax: ['RECONSTRUCTION'],
  paymentsFrom: '2026-01-01', paymentsTo: '2026-12-31', sourceUrl: 's', sheetUrl: 'x', legalBasis: 'b',
  verifiedOn: '2026-12-22', belowFirstRow: { kou: [0, 0, 0, 0, 0, 0, 0, 0], otsuPer100000: 3063, otsuRounding: 'FLOOR' },
};

// ---------------------------------------------------------------- PDF text

test('rowsFromPdfText reads 11-amount rows, the 740,000円 row and the line below the first row', () => {
  const p = rowsFromPdfText([
    '  105,000 円未満 0 0 0 0 0 0 0 0 その月の社',
    pdfLine(R1),
    'noise 1,000 2,000',
    pdfLast(LAST),
    '790,000円 81,210 74,750 68,270 61,810 55,350 48,880 42,410 35,950',
  ].join('\n'), 5);
  assert.deepEqual(p.below, { lower: 105000, kou: [0, 0, 0, 0, 0, 0, 0, 0], page: 5 });
  assert.equal(p.rows.size, 2);
  assert.deepEqual(p.rows.get('105000-107000').values, R1.slice(2));
  assert.deepEqual(p.rows.get('740000-740001').values, LAST.slice(2));
  assert.equal(p.rows.get('740000-740001').page, 5);
});

test('a row read twice with different values is a conflict, never one of the readings', () => {
  const changed = [...R1]; changed[10] = 3900;
  const p = rowsFromPdfText([pdfLine(R1), pdfLine(changed)].join('\n'), 1);
  assert.equal(p.rows.has('105000-107000'), false);
  assert.equal(p.conflicts.get('105000-107000').length, 2);
  const m = mergePages([rowsFromPdfText(pdfLine(R1), 1), rowsFromPdfText(pdfLine(changed), 2)]);
  assert.equal(m.rows.has('105000-107000'), false);
  assert.equal(m.conflicts.size, 1);
});

// ---------------------------------------------------------------- spreadsheet grid

test('tableFromGrid finds the columns by their headers, not by position', () => {
  const plain = tableFromGrid(officialGrid([R1, R2]));
  const swapped = tableFromGrid(officialGrid([R1, R2], { swap: true }));
  assert.deepEqual(plain.errors, []);
  assert.deepEqual(swapped.errors, []);
  assert.deepEqual(plain.rows.get('105000-107000').values, R1.slice(2));
  assert.deepEqual(swapped.rows.get('105000-107000').values, R1.slice(2));
  assert.deepEqual(swapped.columns.kou, [4, 3, 5, 6, 7, 8, 9, 10]);
  assert.equal(plain.below.lower, 105000);
  assert.equal(plain.below.percent, '3.063');
});

test('tableFromGrid reads "740,000円" as [740000, 740001] and skips the lines above the table', () => {
  const g = officialGrid([R1, ['740,000円', null, ...LAST.slice(2)]]);
  g.set(40, new Map([[1, '790,000円'], [3, 81210], [4, 74750], [5, 68270], [6, 61810], [7, 55350], [8, 48880], [9, 42410], [10, 35950]]));
  const t = tableFromGrid(g);
  assert.deepEqual(t.errors, []);
  assert.deepEqual(t.rows.get('740000-740001').values, LAST.slice(2));
  assert.equal(t.aboveTableLines, 1);
});

test('tableFromGrid refuses a line it does not understand, a fraction and a repeated row', () => {
  const g = officialGrid([R1, R1]);
  g.set(30, new Map([[1, 'abc'], [3, 5]]));
  g.set(31, new Map([[1, 109000], [2, 111000], [3, 380.5], [4, 0], [5, 0], [6, 0], [7, 0], [8, 0], [9, 0], [10, 0], [11, 3900]]));
  const t = tableFromGrid(g);
  assert.ok(t.errors.some((e) => /appears twice/.test(e)));
  assert.ok(t.errors.some((e) => /not understood/.test(e)));
  assert.ok(t.errors.some((e) => /380.5 is not a whole number/.test(e)));
});

test('tableFromGrid without the 0人 … 7人 headers is an error', () => {
  assert.match(tableFromGrid(grid([[1, { 1: 105000, 2: 107000, 3: 170 }]])).errors[0], /no header row/);
});

// ---------------------------------------------------------------- cross-check

test('crossCheck: three readings agree → the rows, no disagreement, no error', () => {
  const lines = [pdfLine(R1), pdfLine(R2), pdfLast(LAST)];
  const cc = crossCheck({ sheet: sheetOf([R1, R2, LAST]), layout: extraction(lines), raw: extraction(lines) });
  assert.deepEqual(cc.errors, []);
  assert.deepEqual(cc.disagreements, []);
  assert.deepEqual(cc.rows, [R1, R2, LAST]);
});

test('crossCheck: layout ≠ raw is refused until the page check holds the sheet value on that page', () => {
  const wrong = [...R2]; wrong[10] = 3700;
  const sheet = sheetOf([R1, R2]);
  const layout = extraction([pdfLine(R1), pdfLine(wrong)], 3);
  const raw = extraction([pdfLine(R1), pdfLine(R2)], 3);
  const refused = crossCheck({ sheet, layout, raw });
  assert.equal(refused.errors.length, 1);
  assert.match(refused.errors[0], /107000-109000 乙: the extractions disagree .*look at page 3/);
  assert.equal(refused.disagreements[0].settled, false);

  const settled = crossCheck({ sheet, layout, raw, pageChecks: [{ page: 3, row: R2 }] });
  assert.deepEqual(settled.errors, []);
  assert.deepEqual(settled.disagreements.map((d) => [d.key, d.column, d.layout, d.raw, d.sheet, d.page, d.settled]),
    [['107000-109000', '乙', 3700, 3800, 3800, 3, true]]);

  const otherPage = crossCheck({ sheet, layout, raw, pageChecks: [{ page: 4, row: R2 }] });
  assert.ok(otherPage.errors.some((e) => /page check says 3800 on page 4/.test(e)));
  assert.ok(otherPage.errors.some((e) => /names page 4, the extractions page 3/.test(e)));
});

test('crossCheck: a row only one extraction found counts as a disagreement too', () => {
  const sheet = sheetOf([R1, R2]);
  const cc = crossCheck({ sheet, layout: extraction([pdfLine(R1)], 2), raw: extraction([pdfLine(R1), pdfLine(R2)], 2) });
  assert.equal(cc.disagreements.length, 9);
  assert.equal(cc.errors.length, 9);
  assert.deepEqual(crossCheck({ sheet, layout: extraction([pdfLine(R1)], 2), raw: extraction([pdfLine(R1), pdfLine(R2)], 2),
    pageChecks: [{ page: 2, row: R2 }] }).errors, []);
});

test('crossCheck: a sheet cell equal to neither extraction is refused, page check or not', () => {
  const typo = [...R2]; typo[2] = 290;
  const lines = [pdfLine(R1), pdfLine(R2)];
  const cc = crossCheck({ sheet: sheetOf([R1, typo]), layout: extraction(lines), raw: extraction(lines), pageChecks: [{ page: 1, row: typo }] });
  assert.ok(cc.errors.some((e) => /107000-109000 甲0: spreadsheet 290 equals neither PDF extraction/.test(e)));
});

test('crossCheck: a page check that differs from the sheet is refused', () => {
  const lines = [pdfLine(R1), pdfLine(R2)];
  const misread = [...R2]; misread[3] = 10;
  const cc = crossCheck({ sheet: sheetOf([R1, R2]), layout: extraction(lines), raw: extraction(lines), pageChecks: [{ page: 1, row: misread }] });
  assert.ok(cc.errors.some((e) => /page check 107000-109000 \(page 1\) reads/.test(e)));
});

test('crossCheck: a PDF row missing from the sheet, or a sheet row in no extraction, is refused', () => {
  const both = [pdfLine(R1), pdfLine(R2)];
  const missing = crossCheck({ sheet: sheetOf([R1]), layout: extraction(both), raw: extraction(both) });
  assert.ok(missing.errors.some((e) => /107000-109000 is in the PDF but not in the spreadsheet/.test(e)));
  const extra = crossCheck({ sheet: sheetOf([R1, R2]), layout: extraction([pdfLine(R1)]), raw: extraction([pdfLine(R1)]) });
  assert.ok(extra.errors.some((e) => /107000-109000 .* is in neither PDF extraction/.test(e)));
});

// ---------------------------------------------------------------- contract §5.3

test('checkTable accepts a good table', () => {
  assert.deepEqual(checkTable(META, [R1, R2, [109000, 740000, 380, 0, 0, 0, 0, 0, 0, 0, 3900], LAST]), []);
});

test('checkTable refuses what §5.3 refuses', () => {
  const rows = [R1, R2, [109000, 740000, 380, 0, 0, 0, 0, 0, 0, 0, 3900], LAST];
  const gap = [R1, [108000, 740000, ...R2.slice(2)], LAST];
  assert.ok(checkTable(META, gap).some((e) => /not contiguous/.test(e)));
  const kouUp = [R1, [107000, 740000, 280, 300, 0, 0, 0, 0, 0, 0, 3800], LAST];
  assert.ok(checkTable(META, kouUp).some((e) => /甲1 \(300\) above 甲0 \(280\)/.test(e)));
  const down = [R1, [107000, 740000, 160, 0, 0, 0, 0, 0, 0, 0, 3800], LAST];
  assert.ok(checkTable(META, down).some((e) => /甲0 160 below the row before/.test(e)));
  assert.ok(checkTable(META, rows.slice(0, 3)).some((e) => /last row must be \[740000, 740001\]/.test(e)));
  assert.ok(checkTable(META, [R1]).some((e) => /at least 2 rows/.test(e)));
  assert.ok(checkTable(META, [R1.slice(0, 10), ...rows.slice(1)]).some((e) => /11 non-negative integers/.test(e)));
  assert.ok(checkTable({ ...META, paymentsTo: '2027-12-31' }, rows).some((e) => /paymentsTo/.test(e)));
  assert.ok(checkTable({ ...META, legalBasis: ' ' }, rows).some((e) => /legalBasis must not be blank/.test(e)));
  assert.ok(checkTable({ ...META, surtax: ['OTHER'] }, rows).some((e) => /surtax/.test(e)));
  assert.ok(checkTable({ ...META, verifiedOn: '22/12/2026' }, rows).some((e) => /verifiedOn/.test(e)));
  const round = { ...META, belowFirstRow: { ...META.belowFirstRow, otsuRounding: 'HALF_UP' } };
  assert.ok(checkTable(round, rows).some((e) => /FLOOR/.test(e)));
  const kou = { ...META, belowFirstRow: { ...META.belowFirstRow, kou: [0, 0, 0, 0, 0, 0, 0] } };
  assert.ok(checkTable(kou, rows).some((e) => /8 zeros/.test(e)));
});

test('checkContractValues finds the row of each base and compares the column', () => {
  const rows = [R1, R2, [109000, 740000, 380, 0, 0, 0, 0, 0, 0, 0, 3900], LAST];
  assert.deepEqual(checkContractValues(rows, [[105000, '甲0', 170], [106999, '乙', 3800], [740000, '甲7', 26410]]), []);
  assert.match(checkContractValues(rows, [[107000, '乙', 3900]])[0], /table 3800, contract §9 3900/);
  assert.match(checkContractValues(rows, [[740001, '乙', 1]])[0], /0 rows hold/);
  assert.match(checkContractValues(rows, [[105000, '丙', 1]])[0], /unknown column/);
});

// ---------------------------------------------------------------- output and small parts

test('formatTable writes CRLF, one row per line, and reads back to the same values', () => {
  const rows = [R1, R2, LAST];
  const text = formatTable(META, rows);
  assert.ok(text.endsWith('}\r\n'));
  assert.equal(text.replace(/\r\n/g, '').includes('\n'), false);
  const lines = text.split('\r\n');
  assert.ok(lines.includes('    [105000,107000,170,0,0,0,0,0,0,0,3800],'));
  assert.ok(lines.includes('    [740000,740001,71680,65210,58750,52290,45810,39350,32890,26410,259200]'));
  const back = JSON.parse(text);
  assert.deepEqual(back.rows, rows);
  assert.deepEqual({ ...back, rows: undefined }, { ...META, rows: undefined });
});

test('per100000 and squash', () => {
  assert.equal(per100000('3.063'), 3063);
  assert.equal(per100000('10'), 10000);
  assert.equal(per100000('0.5'), 500);
  assert.equal(per100000('3.0631'), null);
  assert.equal(per100000(undefined), null);
  assert.equal(squash('月　額　表（令和８年４月30日 ）'), '月額表（令和8年4月30日）');
});

// ---------------------------------------------------------------- spreadsheet readers

function zip(files) {
  const locals = [];
  const central = [];
  let offset = 0;
  for (const [name, text] of Object.entries(files)) {
    const data = Buffer.from(text, 'utf8');
    const packed = deflateRawSync(data);
    const n = Buffer.from(name, 'utf8');
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt16LE(8, 8);
    local.writeUInt32LE(packed.length, 18); local.writeUInt32LE(data.length, 22); local.writeUInt16LE(n.length, 26);
    const c = Buffer.alloc(46);
    c.writeUInt32LE(0x02014b50, 0); c.writeUInt16LE(20, 4); c.writeUInt16LE(20, 6); c.writeUInt16LE(8, 10);
    c.writeUInt32LE(packed.length, 20); c.writeUInt32LE(data.length, 24); c.writeUInt16LE(n.length, 28); c.writeUInt32LE(offset, 42);
    locals.push(local, n, packed);
    central.push(c, n);
    offset += 30 + n.length + packed.length;
  }
  const cd = Buffer.concat(central);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(central.length / 2, 8); end.writeUInt16LE(central.length / 2, 10);
  end.writeUInt32LE(cd.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, cd, end]);
}

test('readWorkbook reads an .xlsx: shared strings without their furigana, numbers, inline strings, formulas counted', () => {
  const dir = mkdtempSync(join(tmpdir(), 'taxtest-'));
  try {
    const path = join(dir, 't.xlsx');
    writeFileSync(path, zip({
      'xl/workbook.xml': '<workbook><sheets><sheet name="月額表" sheetId="1" r:id="rId1"/></sheets></workbook>',
      'xl/_rels/workbook.xml.rels': '<Relationships><Relationship Id="rId1" Type="x" Target="worksheets/sheet1.xml"/></Relationships>',
      'xl/sharedStrings.xml': '<sst><si><t>740,000円</t><rPh sb="7" eb="8"><t>エン</t></rPh><phoneticPr fontId="1"/></si>'
        + '<si><r><t>0</t></r><r><t xml:space="preserve">  人</t></r></si></sst>',
      'xl/worksheets/sheet1.xml': '<worksheet><sheetData><row r="1"><c r="B1" t="s"><v>0</v></c><c r="D1" t="s"><v>1</v></c>'
        + '<c r="L1"><v>259200</v></c><c r="AA1" t="inlineStr"><is><t>a&amp;b</t></is></c><c r="M1"><f>L1*2</f><v>518400</v></c></row></sheetData></worksheet>',
    }));
    const wb = readWorkbook(path);
    assert.equal(wb.format, 'xlsx');
    const s = wb.sheets[0];
    assert.equal(s.name, '月額表');
    assert.equal(s.formulas, 1);
    const row = s.grid.get(0);
    assert.equal(row.get(1), '740,000円');
    assert.equal(row.get(3), '0  人');
    assert.equal(row.get(11), 259200);
    assert.equal(row.get(26), 'a&b');
    assert.equal(row.get(12), 518400);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

/** An OLE2 file (512-byte sectors) holding one stream "Workbook" in ordinary sectors. */
function cfb(stream) {
  const S = 512;
  const data = Buffer.concat([stream, Buffer.alloc((S - (stream.length % S)) % S)]);
  const nData = data.length / S;
  const fat = Buffer.alloc(S, 0xff);
  // sector 0 = FAT, sector 1 = directory, sectors 2… = the stream
  fat.writeUInt32LE(0xfffffffd, 0);
  fat.writeUInt32LE(0xfffffffe, 4);
  for (let i = 0; i < nData; i++) fat.writeUInt32LE(i === nData - 1 ? 0xfffffffe : 3 + i, 4 * (2 + i));
  const head = Buffer.alloc(S);
  Buffer.from([0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1]).copy(head, 0);
  head.writeUInt16LE(9, 0x1e); head.writeUInt16LE(6, 0x20); head.writeUInt32LE(1, 0x2c); head.writeUInt32LE(1, 0x30);
  head.writeUInt32LE(4096, 0x38); head.writeUInt32LE(0xfffffffe, 0x3c); head.writeUInt32LE(0xfffffffe, 0x44);
  for (let i = 0; i < 109; i++) head.writeUInt32LE(i === 0 ? 0 : 0xffffffff, 0x4c + 4 * i);
  const dir = Buffer.alloc(S);
  const entry = (i, name, type, start, size) => {
    const n = Buffer.from(`${name}\0`, 'utf16le');
    n.copy(dir, 128 * i); dir.writeUInt16LE(n.length, 128 * i + 0x40); dir[128 * i + 0x42] = type;
    dir.writeUInt32LE(start, 128 * i + 0x74); dir.writeUInt32LE(size, 128 * i + 0x78);
  };
  entry(0, 'Root Entry', 5, 0xfffffffe, 0);
  entry(1, 'Workbook', 2, 2, stream.length);
  return Buffer.concat([head, fat, dir, data]);
}

function rec(type, body) {
  const h = Buffer.alloc(4);
  h.writeUInt16LE(type, 0); h.writeUInt16LE(body.length, 2);
  return Buffer.concat([h, body]);
}
const u16 = (n) => { const b = Buffer.alloc(2); b.writeUInt16LE(n); return b; };
const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
const cell = (r, c) => Buffer.concat([u16(r), u16(c), u16(0)]);

test('readWorkbook reads a BIFF8 .xls: SST over a CONTINUE, LABELSST, NUMBER, RK (integer, ×100, double) and MULRK', () => {
  const bof = (kind) => rec(0x0809, Buffer.concat([u16(0x0600), u16(kind), Buffer.alloc(12)]));
  // SST: "乙" (UTF-16), "円未満", then a string split by a CONTINUE whose first byte switches to 8-bit characters.
  const s1 = Buffer.concat([u16(1), Buffer.from([1]), Buffer.from('乙', 'utf16le')]);
  const s2 = Buffer.concat([u16(3), Buffer.from([1]), Buffer.from('円未満', 'utf16le')]);
  const s3a = Buffer.concat([u16(6), Buffer.from([1]), Buffer.from('ab', 'utf16le')]);
  const sst = rec(0x00fc, Buffer.concat([u32(3), u32(3), s1, s2, s3a]));
  const cont = rec(0x003c, Buffer.concat([Buffer.from([0]), Buffer.from('cdef', 'latin1')]));
  const sheetName = Buffer.from('月額表', 'utf16le');
  const sheetBody = (offset) => Buffer.concat([u32(offset), Buffer.from([0, 0, 3, 1]), sheetName]);
  const globalsWithout = Buffer.concat([bof(5), rec(0x0085, sheetBody(0)), sst, cont, rec(0x000a, Buffer.alloc(0))]);
  const rkInt = (n) => u32(((n << 2) | 2) >>> 0);
  const rk100 = (n) => u32(((n << 2) | 3) >>> 0);
  const dbl = Buffer.alloc(8); dbl.writeDoubleLE(1.5);
  const rkDouble = u32(dbl.readUInt32LE(4) >>> 0);
  const sheet = Buffer.concat([
    bof(0x10),
    rec(0x00fd, Buffer.concat([cell(0, 11), u32(0)])),
    rec(0x00fd, Buffer.concat([cell(1, 2), u32(1)])),
    rec(0x00fd, Buffer.concat([cell(1, 5), u32(2)])),
    rec(0x0203, Buffer.concat([cell(2, 1), (() => { const b = Buffer.alloc(8); b.writeDoubleLE(105000); return b; })()])),
    rec(0x027e, Buffer.concat([cell(2, 3), rkInt(170)])),
    rec(0x027e, Buffer.concat([cell(2, 4), rk100(12345)])),
    rec(0x027e, Buffer.concat([cell(2, 5), rkDouble])),
    rec(0x00bd, Buffer.concat([u16(3), u16(3), u16(0), rkInt(280), u16(0), rkInt(0), u16(0), rkInt(259200), u16(4)])),
    rec(0x000a, Buffer.alloc(0)),
  ]);
  const globals = Buffer.concat([bof(5), rec(0x0085, sheetBody(globalsWithout.length)), sst, cont, rec(0x000a, Buffer.alloc(0))]);
  const stream = Buffer.concat([globals, sheet, Buffer.alloc(Math.max(0, 4200 - globals.length - sheet.length))]);
  const dir = mkdtempSync(join(tmpdir(), 'taxtest-'));
  try {
    const path = join(dir, 't.xls');
    writeFileSync(path, cfb(stream));
    const wb = readWorkbook(path);
    assert.equal(wb.format, 'xls');
    assert.deepEqual(wb.sheets.map((s) => s.name), ['月額表']);
    const g = wb.sheets[0].grid;
    assert.equal(g.get(0).get(11), '乙');
    assert.equal(g.get(1).get(2), '円未満');
    assert.equal(g.get(1).get(5), 'abcdef');
    assert.equal(g.get(2).get(1), 105000);
    assert.equal(g.get(2).get(3), 170);
    assert.equal(g.get(2).get(4), 123.45);
    assert.equal(g.get(2).get(5), 1.5);
    assert.deepEqual([3, 4, 5].map((c) => g.get(3).get(c)), [280, 0, 259200]);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('readWorkbook refuses a file that is neither format', () => {
  const dir = mkdtempSync(join(tmpdir(), 'taxtest-'));
  try {
    const path = join(dir, 'x.pdf');
    writeFileSync(path, '%PDF-1.7');
    assert.throws(() => readWorkbook(path), /neither an .xlsx/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
