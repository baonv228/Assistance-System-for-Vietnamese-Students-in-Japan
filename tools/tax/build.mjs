#!/usr/bin/env node
// Builds src/main/resources/work/tax/withholding-<year>.json from the official 国税庁 files (contract §5).
//
//   node tools/tax/build.mjs --dir <folder with the official files> [--year 2026] [--dry-run]
//
// For every year of sources.json it reads the spreadsheet (.xls or .xlsx) and the PDF twice (pdftotext -layout and
// -raw, Xpdf 4), cross-checks the three readings cell by cell (table.mjs crossCheck), checks the title, the legal basis,
// the "円未満" line and the rules of contract §5.3, and prints every disagreement between the two PDF readings with the
// page it is on. It writes nothing unless every year passes; then it writes every year's file (CRLF).
// Nothing is downloaded: the files are fetched by hand from the URLs of sources.json (README.md).

import { execFileSync, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { readWorkbook } from './sheets.mjs';
import { checkContractValues, checkTable, crossCheck, formatTable, gridText, mergePages, per100000, rowsFromPdfText, squash, tableFromGrid } from './table.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const OUT_DIR = resolve(HERE, '../../src/main/resources/work/tax');

const args = process.argv.slice(2);
const opt = (name) => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : undefined; };
const dir = opt('--dir');
const dryRun = args.includes('--dry-run');
const onlyYears = args.flatMap((a, i) => (a === '--year' ? [Number(args[i + 1])] : []));
const pdftotext = opt('--pdftotext') ?? 'pdftotext';
if (!dir) {
  console.error('usage: node tools/tax/build.mjs --dir <folder with the official files> [--year 2026] [--dry-run]');
  process.exit(2);
}

const sources = JSON.parse(readFileSync(join(HERE, 'sources.json'), 'utf8')).years
  .filter((y) => !onlyYears.length || onlyYears.includes(y.taxYear));
const pageChecks = JSON.parse(readFileSync(join(HERE, 'pdf-page-checks.json'), 'utf8'));

const v = spawnSync(pdftotext, ['-v'], { encoding: 'utf8' });
if (v.error) {
  console.error(`cannot run ${pdftotext}: ${v.error.message}`);
  process.exit(2);
}
console.log(`pdftotext: ${`${v.stdout}${v.stderr}`.split(/\r?\n/)[0].trim()} (the rules were checked with Xpdf 4.00)`);

function pages(pdf, mode) {
  const text = execFileSync(pdftotext, ['-enc', 'UTF-8', `-${mode}`, pdf, '-'],
    { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, stdio: ['ignore', 'pipe', 'ignore'] });
  return text.split('\f').filter((p, i, all) => i < all.length - 1 || p.trim());
}

function fileFacts(path) {
  const bytes = readFileSync(path);
  return `${path.replace(/\\/g, '/').split('/').pop()}  ${bytes.length} bytes  sha256 ${createHash('sha256').update(bytes).digest('hex')}`;
}

const results = [];
for (const y of sources) {
  const errors = [];
  const pdfPath = join(dir, y.pdfFile);
  const sheetPath = join(dir, y.sheetFile);
  console.log(`\n=== ${y.taxYear}`);
  console.log(`  ${fileFacts(pdfPath)}`);
  console.log(`  ${fileFacts(sheetPath)}`);

  const layoutPages = pages(pdfPath, 'layout');
  const rawPages = pages(pdfPath, 'raw');
  const layout = mergePages(layoutPages.map((t, i) => rowsFromPdfText(t, i + 1)));
  const raw = mergePages(rawPages.map((t, i) => rowsFromPdfText(t, i + 1)));

  const wb = readWorkbook(sheetPath);
  const tables = wb.sheets.map((s) => ({ s, t: tableFromGrid(s.grid) })).filter(({ t }) => t.rows?.size);
  if (tables.length !== 1) {
    errors.push(`spreadsheet: ${tables.length} sheets hold table rows (sheets: ${wb.sheets.map((s) => s.name).join(', ')}), expected 1`);
  }
  const { s: ws, t: sheet } = tables[0] ?? { s: { grid: new Map(), formulas: 0, name: '?' }, t: { rows: new Map(), errors: [] } };
  errors.push(...(sheet.errors ?? []));
  console.log(`  spreadsheet (${wb.format}, sheet "${ws.name}", ${ws.formulas} formulas): ${sheet.rows.size} rows, `
    + `${sheet.aboveTableLines ?? 0} lines above 740,000 yen ignored`);
  console.log(`  PDF ${layoutPages.length} pages: -layout ${layout.rows.size} rows (${layout.conflicts.size} read twice differently), `
    + `-raw ${raw.rows.size} rows (${raw.conflicts.size} read twice differently)`);

  // Title, legal basis and the line below the first row, in the sheet and in the PDF text.
  const sheetText = gridText(ws.grid);
  const pdfText = squash(rawPages.join(''));
  const title = `給与所得の源泉徴収税額表（令和${y.taxYear - 2018}年分）`;
  const basis = `月額表（${squash(y.legalBasis)}）`;
  for (const [what, text] of [['spreadsheet', sheetText], ['PDF', pdfText]]) {
    if (!text.includes(title)) errors.push(`${what}: title ${title} not found`);
    if (!text.includes(basis)) errors.push(`${what}: legal basis ${basis} not found`);
  }
  const otsu = per100000(sheet.below?.percent);
  if (otsu !== y.otsuPer100000) errors.push(`spreadsheet: 乙 below the first row is ${sheet.below?.percent}% (${otsu}), sources.json says ${y.otsuPer100000}`);
  if (!pdfText.includes(`その月の社会保険料等控除後の給与等の金額の${sheet.below?.percent}％に相当する金額`)) {
    errors.push(`PDF: the 乙 text "…${sheet.below?.percent}％に相当する金額" not found`);
  }
  const firstLower = Math.min(...[...sheet.rows.values()].map((r) => r.lower));
  for (const [what, below] of [['spreadsheet', sheet.below], ['PDF -raw', raw.below]]) {
    if (!below) { errors.push(`${what}: no "円未満" line`); continue; }
    if (below.lower !== firstLower) errors.push(`${what}: "${below.lower}円未満" but the first row starts at ${firstLower}`);
    if (JSON.stringify(below.kou) !== '[0,0,0,0,0,0,0,0]') errors.push(`${what}: 甲 below the first row is not 0: ${below.kou}`);
  }
  if (layout.below && layout.below.lower !== firstLower) errors.push(`PDF -layout: "${layout.below.lower}円未満" but the first row starts at ${firstLower}`);

  const checks = pageChecks[String(y.taxYear)] ?? { rows: [] };
  const cc = crossCheck({ sheet, layout, raw, pageChecks: checks.rows });
  errors.push(...cc.errors);
  const meta = {
    format: 1, taxYear: y.taxYear, version: y.version, titleJa: y.titleJa, labelVi: y.labelVi, surtax: y.surtax,
    paymentsFrom: `${y.taxYear}-01-01`, paymentsTo: `${y.taxYear}-12-31`, sourceUrl: y.sourceUrl, sheetUrl: y.sheetUrl,
    legalBasis: y.legalBasis, verifiedOn: checks.checkedOn,
    belowFirstRow: { kou: [0, 0, 0, 0, 0, 0, 0, 0], otsuPer100000: otsu, otsuRounding: 'FLOOR' },
  };
  errors.push(...checkTable(meta, cc.rows).map((e) => `§5.3: ${e}`));
  errors.push(...checkContractValues(cc.rows, y.contractValues));
  console.log(`  contract §9 values checked: ${y.contractValues?.length ?? 0}`);

  const byRow = new Map();
  for (const d of cc.disagreements) byRow.set(d.key, [...(byRow.get(d.key) ?? []), d]);
  console.log(`  disagreements between -layout and -raw: ${cc.disagreements.length} cells in ${byRow.size} rows`);
  for (const [k, ds] of byRow) {
    const settled = ds.every((d) => d.settled);
    console.log(`    page ${ds[0].page} row ${k}: ${ds.map((d) => `${d.column} layout ${d.layout ?? '—'} / raw ${d.raw ?? '—'} → sheet ${d.sheet}`).join('; ')}`
      + ` [${settled ? `settled: page ${ds[0].page} read by hand = sheet` : 'NOT settled'}]`);
  }
  console.log(`  rows: ${cc.rows.length}, first ${cc.rows[0]?.slice(0, 2).join('–')}, last ${cc.rows.at(-1)?.slice(0, 2).join('–')}`);
  if (errors.length) {
    console.log(`  REFUSED (${errors.length} problems):`);
    for (const e of errors) console.log(`    - ${e}`);
  } else console.log('  OK');
  results.push({ y, meta, rows: cc.rows, errors });
}

if (results.some((r) => r.errors.length)) {
  console.error('\nNothing written: fix the problems above (contract §5.2: write only when every cell agrees).');
  process.exit(1);
}
// index.json (kept as it is): ≥ 1 file, every year built here listed, no tax year twice (contract §5.3).
const index = JSON.parse(readFileSync(join(OUT_DIR, 'index.json'), 'utf8'));
const indexErrors = [];
if (!Array.isArray(index.files) || !index.files.length) indexErrors.push('index.json lists no file');
const years = new Map();
for (const f of index.files ?? []) {
  const built = results.find((r) => `withholding-${r.y.taxYear}.json` === f);
  let year;
  try { year = built ? built.y.taxYear : JSON.parse(readFileSync(join(OUT_DIR, f), 'utf8')).taxYear; } catch (e) { indexErrors.push(`index.json: ${f}: ${e.message}`); continue; }
  if (years.has(year)) indexErrors.push(`index.json: ${f} and ${years.get(year)} are both tax year ${year}`);
  years.set(year, f);
}
for (const { y } of results) {
  if (!index.files?.includes(`withholding-${y.taxYear}.json`)) indexErrors.push(`index.json does not list withholding-${y.taxYear}.json`);
}
if (indexErrors.length) {
  for (const e of indexErrors) console.error(`  - ${e}`);
  console.error('\nNothing written.');
  process.exit(1);
}
for (const { y, meta, rows } of results) {
  const name = `withholding-${y.taxYear}.json`;
  if (dryRun) { console.log(`dry run: would write ${name} (${rows.length} rows)`); continue; }
  writeFileSync(join(OUT_DIR, name), formatTable(meta, rows));
  console.log(`written ${join(OUT_DIR, name)} (${rows.length} rows)`);
}
