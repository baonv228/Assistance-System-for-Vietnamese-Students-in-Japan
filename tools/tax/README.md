# Withholding tables (源泉徴収税額表 月額表)

`build.mjs` writes `src/main/resources/work/tax/withholding-<year>.json` (contract §5.1 of
`docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md`) from the official 国税庁 files. The JSON files are only ever
written by this script, never by hand. `index.json` is kept as it is (the script checks it lists every year once).

| File | What it does |
|---|---|
| `build.mjs` | reads the files, cross-checks them, prints every disagreement with its page, writes the JSON (CRLF) |
| `sheets.mjs` | reads the official spreadsheets: `.xlsx` (zip, Node `zlib`) and `.xls` (BIFF8 in an OLE2 file, own reader) |
| `table.mjs` | pure functions: rows from the sheet grid and from `pdftotext` text, cross-check, contract §5.3 checks, output |
| `sources.json` | per year: URLs, fixed JSON values (version, titles, legal basis …), contract §9 expected values |
| `pdf-page-checks.json` | rows read by a person on the PDF page where the two PDF extractions disagree |
| `build.test.mjs` | `node --test tools/tax/build.test.mjs` (20 tests on made-up inputs) |

Needs Node ≥ 20 and `pdftotext` (Xpdf 4.00 was used; `--pdftotext <path>` if it is not on PATH). No npm package, no
Excel, nothing downloaded by the script.

## Official files (fetched 2026-12-22 from www.nta.go.jp only; not committed)

Index pages: https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/01.htm and …/zeigakuhyo2027/01.htm.

| Saved as | URL | Bytes | SHA-256 |
|---|---|---|---|
| `2026-01-07.pdf` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.pdf | 670,523 | `c583c9c33cb4e99f4a1505431f2aa768a585b84f09bb9bfb6929b0e8b0c37699` |
| `2026-01-07.xls` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/01-07.xls | 81,408 | `50aafa072df1bb6b6aa253a021f7cc246265c3f2393f9988ee01ad121bc4f310` |
| `2027-01-07.pdf` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.pdf | 671,467 | `9de9d1564dfcf00922b33feaa508dbffde97516d98c9ae2aeecae3be4aa810d6` |
| `2027-01-07.xlsx` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/01-07.xlsx | 50,901 | `f2f331de1207ae0da6a3f416c7ad233de9411b0210a65e928c39527f1791fea5` |
| `2026-19-22.pdf` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2026/data/19-22.pdf | 747,306 | `fbed5287d5e99b6d340655763f1809ae4cde6d6c5b762e5d995a05630620e42e` |
| `2027-19-22.pdf` | https://www.nta.go.jp/publication/pamph/gensen/zeigakuhyo2027/data/19-22.pdf | 707,059 | `ce2ac0cc772c728d41f9690fa0d62c96035738dda1d425ebe4655dfc61f167d6` |

The 2026 spreadsheet exists only as `.xls` (`…/zeigakuhyo2026/data/01-07.xlsx` answers 404). The 2027 `.xlsx` holds
constant values (no formula). The 19-22 PDFs (how to use the tables) are not read by the script: they hold the V-01
rule below and a few table rows used as extra evidence.

## Run

```
# put the official files in a new, empty folder outside the repository, named as above, then:
node tools/tax/build.mjs --dir <folder> --dry-run     # check only
node tools/tax/build.mjs --dir <folder>               # check, then write both files
node --test tools/tax/build.test.mjs
```

It prints the size and SHA-256 of each input: compare them with the table above.

## What is checked before anything is written (contract §5.2, §11.18)

The PDF is the document of record. Every row is keyed by (lower, upper), never by position.

1. The spreadsheet is read with its columns found by their headers (以上, 未満, 0人 … 7人, 乙). The "N円未満" line
   (甲 0 everywhere, 乙 "…の3.063％に相当する金額") gives the first lower bound and 乙 below it, as 3063 per 100,000.
   "740,000円" is stored as `[740000, 740001]`. Lines of the formula part above 740,000 yen are counted and skipped;
   any other line is an error.
2. The PDF is read twice with `pdftotext -enc UTF-8`: `-layout` and `-raw`, page by page.
3. A row in the PDF and not in the sheet, a sheet row in neither extraction, or a sheet cell equal to neither
   extraction: refused.
4. A cell where `-layout` ≠ `-raw` (or only one of them found the row) is accepted only when the sheet equals one of
   them AND `pdf-page-checks.json` holds the same value for that row on the same page (read by a person on the page).
   A page-check row that differs from the sheet is refused too.
5. Title (給与所得の源泉徴収税額表（令和N年分）), legal basis and the 3.063 % sentence must be in the sheet and the PDF.
6. Every rule of contract §5.3, the contract §9 expected values (`contractValues`), and `index.json` (every year
   listed, no tax year twice).

Nothing is written unless both years pass.

## Disagreements of 2026-12-22 (all on the PDF; settled by sheet + page)

`-raw` was right every time; `-layout` dropped rows and shifted values in the 340,000–410,000 band.

- 2026, page 3: rows 365k, 371k, 386k, 389k, 401k, 404k missing from `-layout`; 乙 shifted at 368k (74,900 vs 76,000),
  374k (76,000 / 77,800), 380k (80,600 / 79,600), 383k (83,600 / 80,600), 395k (88,700 / 87,100), 398k (92,200 / 88,700).
  Page 5: the "740,000円" row missing from `-layout`. 69 cells in 13 rows.
- 2027, page 3: rows 344k, 350k, 374k, 380k, 395k, 398k missing from `-layout`; 347k and 353k carry the row above's
  甲1–甲6 and 乙 in `-layout`; 乙 shifted at 377k, 383k, 389k, 392k. 71 cells in 12 rows.

The pages were looked at as images: `pdftoppm` is not installed and Windows' PDF renderer refused the 2026 PDF, so
each page was rendered by Chrome's PDF viewer (headless, 190 %) and the rows were enlarged 1.5× to read them. The
19-22 PDFs reprint 15 rows of page 3 each in their examples (2026: 332k–374k, 2027: 341k–383k): every 甲 value
equals the generated table and every 乙 begins with the same digits (the example's frame cuts its last digit).

All rows equal the provisional files they replace (which came from `-raw`); only the header changed (version,
sheetUrl, legalBasis, verifiedOn).

## Rules found in official text

- V-01, 乙 below the first row, 1 yen fractions are dropped: 19-22 PDF of each year, ⑵ 月額表乙欄の使用例
  ("…（80, 750円×3. 063％、 1 円未満の端数は切り捨てます。）…"); also タックスアンサー No.2507 (注2).
- V-03, the 扶養控除等申告書 goes to one payer: 所得税法 第194条第1項 ("…その支払者が二以上ある場合には、主たる
  給与等の支払者…"), タックスアンサー No.2520 (主たる給与 = the payer that has the 申告書; 従たる給与 → 乙欄).

## Not modelled (contract §11.19)

- 乙 with a 従たる給与についての扶養控除等申告書 (1,610 yen less per dependent declared there).
- 甲 with more than 7 dependents (1,610 yen less per dependent above 7).
- Amounts above 740,000 yen (the formula part of the table): unsupported (`supportedBelow` = 740,001).

## A new year

1. Download the new year's `01-07.pdf` and its spreadsheet from the index page into a new empty folder; note size
   and SHA-256 here.
2. Add the year to `sources.json` (version `<year>.1`, titles, surtax, URLs, legal basis as printed, file names,
   contract values if any) and its file to `index.json` (an index change is reviewed by the lead).
3. `--dry-run`, read every reported disagreement on its PDF page, add those rows to `pdf-page-checks.json` with
   `checkedOn`, run again, then write. Add hand-checked rows to `WithholdingTableDataTest` read from the PDF.
