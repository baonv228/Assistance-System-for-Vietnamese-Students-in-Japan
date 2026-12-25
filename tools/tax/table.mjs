// Pure functions of the tax-table generator (no file or process access, so build.test.mjs can test them):
// read the rows out of a spreadsheet grid and out of pdftotext output, cross-check the three readings, check the
// rules of contract §5.3 and write the JSON of contract §5.1.

/** Column names of a row after [lower, upper]: 甲 0 … 甲 7, 乙. */
export const COLUMNS = ['甲0', '甲1', '甲2', '甲3', '甲4', '甲5', '甲6', '甲7', '乙'];
/** "740,000円" = exactly 740,000 yen: stored as [740000, 740001) (contract §5.1, Q-12). */
export const LAST_LOWER = 740000;
export const LAST_UPPER = 740001;

const AMOUNT = /^\d{1,3}(,\d{3})*$/;
const amount = (s) => Number(s.replace(/,/g, ''));

/** Text without any white space (ASCII or ideographic) and with full-width digits made ASCII. */
export function squash(s) {
  return String(s).replace(/[\s\u3000]+/g, '').replace(/[０-９]/g, (d) => String.fromCharCode(d.charCodeAt(0) - 0xfee0));
}

const key = (lower, upper) => `${lower}-${upper}`;

// ---------------------------------------------------------------- spreadsheet

/**
 * The table of a spreadsheet grid. Columns are found by their headers ("以上", "未満", "0人" … "7人", "乙"), never by
 * position; every header block of the sheet must name the same columns. Rows: lower and upper and the 9 taxes as
 * numbers; "740,000円" with 9 taxes; the "<first>円未満" line (甲 0 everywhere, 乙 as a percentage). Lines starting with
 * a larger "N円" (the formula part above 740,000 yen) are counted and ignored; any other line holding a number in a tax
 * column is an error.
 */
export function tableFromGrid(grid) {
  const errors = [];
  const text = (v) => (typeof v === 'string' ? squash(v) : null);
  const headerSets = [];
  for (const [r, cells] of grid) {
    const kou = [];
    for (const [c, v] of cells) {
      const m = /^([0-7])人$/.exec(text(v) ?? '');
      if (m) kou[Number(m[1])] = c;
    }
    if (kou.filter((c) => c !== undefined).length === 8) headerSets.push({ row: r, kou });
  }
  if (!headerSets.length) return { errors: ['sheet: no header row with "0人" … "7人"'] };
  const findNear = (row, label) => {
    for (let r = row - 3; r <= row + 3; r++) {
      for (const [c, v] of grid.get(r) ?? []) if (text(v) === label) return c;
    }
    return undefined;
  };
  const cols = headerSets.map(({ row, kou }) => ({
    lower: findNear(row, '以上'), upper: findNear(row, '未満'), kou, otsu: findNear(row, '乙'),
  }));
  const first = cols[0];
  for (const c of cols) {
    if (JSON.stringify(c) !== JSON.stringify(first)) errors.push(`sheet: header blocks name different columns: ${JSON.stringify(cols)}`);
  }
  if ([first.lower, first.upper, first.otsu].includes(undefined)) {
    return { errors: [...errors, `sheet: header "以上", "未満" or "乙" not found: ${JSON.stringify(first)}`] };
  }
  const valueCols = [...first.kou, first.otsu];
  if (new Set([first.lower, first.upper, ...valueCols]).size !== 11) errors.push('sheet: two headers share a column');

  const rows = new Map();
  let below = null;
  let aboveTableLines = 0;
  for (const r of [...grid.keys()].sort((a, b) => a - b)) {
    const cells = grid.get(r);
    const lower = cells.get(first.lower);
    const upper = cells.get(first.upper);
    const values = valueCols.map((c) => cells.get(c));
    const numeric = values.map((v) => typeof v === 'number');
    if (!numeric.some(Boolean) && typeof lower !== 'number') continue;
    const where = `sheet row ${r + 1}`;
    for (const v of values) {
      if (typeof v === 'number' && (!Number.isInteger(v) || v < 0)) errors.push(`${where}: ${v} is not a whole number of yen`);
    }
    if (typeof lower === 'number' && typeof upper === 'number' && numeric.every(Boolean)) {
      const k = key(lower, upper);
      if (rows.has(k)) errors.push(`${where}: row ${k} appears twice`);
      rows.set(k, { lower, upper, values, where });
    } else if (typeof lower === 'number' && text(upper) === '円未満') {
      const percent = /の([\d.]+)％に相当する金額$/.exec(text(values[8]) ?? '');
      if (below) errors.push(`${where}: a second "円未満" line`);
      below = { lower, kou: values.slice(0, 8), percent: percent?.[1] ?? null, otsuText: text(values[8]) };
    } else if (text(lower) === '740,000円' && upper === undefined && numeric.every(Boolean)) {
      const k = key(LAST_LOWER, LAST_UPPER);
      if (rows.has(k)) errors.push(`${where}: row 740,000円 appears twice`);
      rows.set(k, { lower: LAST_LOWER, upper: LAST_UPPER, values, where });
    } else if (/^[\d,]+円$/.test(text(lower) ?? '') && amount(text(lower).slice(0, -1)) > LAST_LOWER) {
      aboveTableLines++;
    } else {
      errors.push(`${where}: line not understood (lower ${JSON.stringify(lower)}, upper ${JSON.stringify(upper)})`);
    }
  }
  return { rows, below, aboveTableLines, columns: first, errors };
}

/** Every text cell of the grid, squashed, joined: for the title and legal basis checks. */
export function gridText(grid) {
  const parts = [];
  for (const r of [...grid.keys()].sort((a, b) => a - b)) {
    for (const c of [...grid.get(r).keys()].sort((a, b) => a - b)) {
      const v = grid.get(r).get(c);
      if (typeof v === 'string') parts.push(squash(v));
    }
  }
  return parts.join('');
}

// ---------------------------------------------------------------- pdftotext

/**
 * Rows of one page of pdftotext output (-layout or -raw). A row is a line of exactly 11 amounts, or "740,000円" and
 * 9 amounts. The "<first> 円未満 0 … 0" line gives the first lower bound. A key read twice with different values is
 * kept as a conflict (both readings), never as one of them.
 */
export function rowsFromPdfText(pageText, page) {
  const rows = new Map();
  const conflicts = new Map();
  let below = null;
  for (const line of pageText.split(/\r?\n/)) {
    const t = line.trim().split(/\s+/).filter(Boolean);
    let row = null;
    if (t.length === 11 && t.every((x) => AMOUNT.test(x))) {
      const n = t.map(amount);
      row = { lower: n[0], upper: n[1], values: n.slice(2) };
    } else if (t.length === 10 && t[0] === '740,000円' && t.slice(1).every((x) => AMOUNT.test(x))) {
      row = { lower: LAST_LOWER, upper: LAST_UPPER, values: t.slice(1).map(amount) };
    } else if (t.length >= 10 && AMOUNT.test(t[0]) && t[1] === '円未満' && t.slice(2, 10).every((x) => AMOUNT.test(x))) {
      below = { lower: amount(t[0]), kou: t.slice(2, 10).map(amount), page };
    }
    if (!row) continue;
    const k = key(row.lower, row.upper);
    row.page = page;
    if (conflicts.has(k)) conflicts.get(k).push(row);
    else if (rows.has(k) && JSON.stringify(rows.get(k).values) !== JSON.stringify(row.values)) {
      conflicts.set(k, [rows.get(k), row]);
      rows.delete(k);
    } else rows.set(k, row);
  }
  return { rows, conflicts, below };
}

/** Rows of every page of one extraction mode, merged (a key on two pages with different values is a conflict). */
export function mergePages(pages) {
  const rows = new Map();
  const conflicts = new Map();
  let below = null;
  for (const p of pages) {
    for (const [k, v] of p.conflicts) conflicts.set(k, [...(conflicts.get(k) ?? []), ...v]);
    for (const [k, row] of p.rows) {
      if (conflicts.has(k)) conflicts.get(k).push(row);
      else if (rows.has(k) && JSON.stringify(rows.get(k).values) !== JSON.stringify(row.values)) {
        conflicts.set(k, [rows.get(k), row]);
        rows.delete(k);
      } else if (!rows.has(k)) rows.set(k, row);
    }
    if (p.below && !below) below = p.below;
  }
  return { rows, conflicts, below };
}

// ---------------------------------------------------------------- cross-check

/**
 * Cross-checks the spreadsheet with the two PDF extractions (contract §5.2, §11.18). The PDF is the document of record:
 * - a PDF row missing from the sheet, or a sheet row found in neither extraction → error;
 * - every cell must equal the sheet AND at least one extraction, else error;
 * - a cell where the extractions differ (or one lacks the row, or read it twice differently) is a disagreement: it is
 *   settled only when the sheet equals one of them AND `pageChecks` (rows read by a person on the PDF page) holds that
 *   row with the same value on the same page.
 * Every row of `pageChecks` must also equal the sheet row and sit on the page the extractions put it on.
 */
export function crossCheck({ sheet, layout, raw, pageChecks = [] }) {
  const errors = [];
  const disagreements = [];
  const checked = new Map(pageChecks.map((c) => [key(c.row[0], c.row[1]), c]));
  for (const k of new Set([...layout.rows.keys(), ...raw.rows.keys(), ...layout.conflicts.keys(), ...raw.conflicts.keys()])) {
    if (!sheet.rows.has(k)) errors.push(`row ${k} is in the PDF but not in the spreadsheet`);
  }
  for (const [k, s] of sheet.rows) {
    const l = layout.rows.get(k);
    const r = raw.rows.get(k);
    const page = r?.page ?? l?.page ?? raw.conflicts.get(k)?.[0]?.page ?? layout.conflicts.get(k)?.[0]?.page ?? null;
    if (!l && !r) {
      errors.push(`row ${k} (${s.where}) is in neither PDF extraction`);
      continue;
    }
    if (l && r && l.page !== r.page) errors.push(`row ${k}: the extractions put it on pages ${l.page} and ${r.page}`);
    const check = checked.get(k);
    for (let c = 0; c < 9; c++) {
      const sv = s.values[c];
      const lv = l?.values[c];
      const rv = r?.values[c];
      if (sv !== lv && sv !== rv) {
        errors.push(`row ${k} ${COLUMNS[c]}: spreadsheet ${sv} equals neither PDF extraction (layout ${lv ?? '—'}, raw ${rv ?? '—'}), page ${page}`);
        continue;
      }
      if (lv === rv) continue;
      const seen = check ? check.row[2 + c] : undefined;
      const settled = check !== undefined && seen === sv && check.page === page;
      disagreements.push({ key: k, lower: s.lower, upper: s.upper, column: COLUMNS[c], layout: lv ?? null, raw: rv ?? null,
        sheet: sv, page, onPage: seen ?? null, settled });
      if (!settled) {
        errors.push(`row ${k} ${COLUMNS[c]}: the extractions disagree (layout ${lv ?? '—'}, raw ${rv ?? '—'}, sheet ${sv}); `
          + (check ? `the page check says ${seen} on page ${check.page}` : `look at page ${page} and add the row to pdf-page-checks.json`));
      }
    }
  }
  for (const c of pageChecks) {
    const k = key(c.row[0], c.row[1]);
    const s = sheet.rows.get(k);
    if (!s) { errors.push(`page check ${k}: no such row in the spreadsheet`); continue; }
    if (JSON.stringify(c.row.slice(2)) !== JSON.stringify(s.values)) {
      errors.push(`page check ${k} (page ${c.page}) reads ${JSON.stringify(c.row.slice(2))}, the spreadsheet ${JSON.stringify(s.values)}`);
    }
    const page = raw.rows.get(k)?.page ?? layout.rows.get(k)?.page;
    if (page !== undefined && page !== c.page) errors.push(`page check ${k} names page ${c.page}, the extractions page ${page}`);
  }
  const rows = [...sheet.rows.values()].sort((a, b) => a.lower - b.lower).map((s) => [s.lower, s.upper, ...s.values]);
  return { rows, disagreements, errors };
}

// ---------------------------------------------------------------- contract §5.3

/** The load-time rules of contract §5.3 on one table (`meta` = every key but rows; `rows` = arrays). */
export function checkTable(meta, rows) {
  const e = [];
  const year = meta.taxYear;
  if (meta.format !== 1) e.push('format must be 1');
  if (!Number.isInteger(year)) e.push('taxYear must be a whole number');
  if (meta.paymentsFrom !== `${year}-01-01`) e.push('paymentsFrom must be taxYear-01-01');
  if (meta.paymentsTo !== `${year}-12-31`) e.push('paymentsTo must be taxYear-12-31');
  for (const f of ['version', 'titleJa', 'labelVi', 'sourceUrl', 'sheetUrl', 'legalBasis']) {
    if (typeof meta[f] !== 'string' || !meta[f].trim()) e.push(`${f} must not be blank`);
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(meta.verifiedOn ?? '') || Number.isNaN(Date.parse(meta.verifiedOn))) e.push('verifiedOn must be an ISO date');
  if (!Array.isArray(meta.surtax) || !meta.surtax.length || meta.surtax.some((s) => !['RECONSTRUCTION', 'DEFENSE'].includes(s))) {
    e.push('surtax must be a non-empty list of RECONSTRUCTION / DEFENSE');
  }
  const b = meta.belowFirstRow ?? {};
  if (JSON.stringify(b.kou) !== JSON.stringify([0, 0, 0, 0, 0, 0, 0, 0])) e.push('belowFirstRow.kou must be 8 zeros');
  if (!Number.isInteger(b.otsuPer100000) || b.otsuPer100000 < 1 || b.otsuPer100000 > 100000) e.push('otsuPer100000 must be 1 … 100000');
  if (b.otsuRounding !== 'FLOOR') e.push('otsuRounding must be FLOOR');
  if (rows.length < 2) e.push('at least 2 rows');
  rows.forEach((r, i) => {
    if (r.length !== 11 || r.some((x) => !Number.isSafeInteger(x) || x < 0)) e.push(`row ${i}: 11 non-negative integers expected`);
    if (!(r[0] < r[1])) e.push(`row ${i}: lower must be below upper`);
    for (let c = 3; c <= 9; c++) if (r[c] > r[c - 1]) e.push(`row ${r[0]}: 甲${c - 2} (${r[c]}) above 甲${c - 3} (${r[c - 1]})`);
    if (i > 0) {
      const p = rows[i - 1];
      if (p[1] !== r[0]) e.push(`rows not contiguous at ${p[0]}–${p[1]} / ${r[0]}–${r[1]}`);
      for (let c = 2; c <= 10; c++) if (r[c] < p[c]) e.push(`row ${r[0]}: ${COLUMNS[c - 2]} ${r[c]} below the row before (${p[c]})`);
    }
  });
  const last = rows[rows.length - 1];
  if (!last || last[0] !== LAST_LOWER || last[1] !== LAST_UPPER) e.push('the last row must be [740000, 740001]');
  return e;
}

/**
 * The expected values of contract §9 ([base, column, yen], column "甲0" … "甲7" or "乙") against the rows: each base
 * must fall in exactly one row (lower ≤ base < upper) holding that value.
 */
export function checkContractValues(rows, expected) {
  const e = [];
  for (const [base, column, value] of expected ?? []) {
    const c = COLUMNS.indexOf(column);
    const hit = rows.filter((r) => r[0] <= base && base < r[1]);
    if (c < 0) e.push(`contract value ${base} ${column}: unknown column`);
    else if (hit.length !== 1) e.push(`contract value ${base} ${column}: ${hit.length} rows hold ${base}`);
    else if (hit[0][2 + c] !== value) e.push(`contract value ${base} ${column}: table ${hit[0][2 + c]}, contract §9 ${value}`);
  }
  return e;
}

// ---------------------------------------------------------------- output

/** The JSON of contract §5.1: header keys one per line, `belowFirstRow` on one line, one row per line; CRLF. */
export function formatTable(meta, rows) {
  const q = (v) => JSON.stringify(v);
  const lines = [
    '{',
    `  "format": ${meta.format},`,
    `  "taxYear": ${meta.taxYear},`,
    `  "version": ${q(meta.version)},`,
    `  "titleJa": ${q(meta.titleJa)},`,
    `  "labelVi": ${q(meta.labelVi)},`,
    `  "surtax": [${meta.surtax.map(q).join(', ')}],`,
    `  "paymentsFrom": ${q(meta.paymentsFrom)},`,
    `  "paymentsTo": ${q(meta.paymentsTo)},`,
    `  "sourceUrl": ${q(meta.sourceUrl)},`,
    `  "sheetUrl": ${q(meta.sheetUrl)},`,
    `  "legalBasis": ${q(meta.legalBasis)},`,
    `  "verifiedOn": ${q(meta.verifiedOn)},`,
    `  "belowFirstRow": {"kou": [${meta.belowFirstRow.kou.join(',')}], "otsuPer100000": ${meta.belowFirstRow.otsuPer100000}, `
      + `"otsuRounding": ${q(meta.belowFirstRow.otsuRounding)}},`,
    '  "rows": [',
    ...rows.map((r, i) => `    [${r.join(',')}]${i < rows.length - 1 ? ',' : ''}`),
    '  ]',
    '}',
  ];
  return lines.join('\r\n') + '\r\n';
}

/** "3.063" → 3063 (per 100,000), exactly, without floating point. */
export function per100000(percent) {
  const m = /^(\d+)(?:\.(\d{1,3}))?$/.exec(percent ?? '');
  if (!m) return null;
  return Number(m[1]) * 1000 + Number((m[2] ?? '').padEnd(3, '0'));
}
