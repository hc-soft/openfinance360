// A table as a file: CSV for any spreadsheet, or a one-sheet .xlsx (Excel, Google Sheets, LibreOffice), without a library.

/** Text, amount (number) or share (`{ pct: 0.05 }`); null leaves the cell empty. */
export type Cell = string | number | { pct: number } | null

export interface SheetRow { cells: Cell[]; bold?: boolean }

/** CSV as the spreadsheets of the language read it: `;` and decimal commas where the comma is the decimal mark. */
export function toCsv(rows: SheetRow[], locale: string): string {
  const comma = new Intl.NumberFormat(locale).format(1.5).includes(',')
  const sep = comma ? ';' : ','
  const num = (v: number, digits: number) => {
    const s = v.toFixed(digits)
    return comma ? s.replace('.', ',') : s
  }
  const text = (v: string) => {
    // A name starting like a formula must stay a name.
    const safe = /^[=+\-@\t\r]/.test(v) ? `'${v}` : v
    return /["\n\r;,]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe
  }
  const cell = (c: Cell) => c == null ? '' : typeof c === 'string' ? text(c) : typeof c === 'number' ? num(c, 2) : `${num(c.pct * 100, 2)} %`
  // The byte order mark tells Excel the file is UTF-8.
  return '\uFEFF' + rows.map((r) => r.cells.map(cell).join(sep)).join('\r\n') + '\r\n'
}

const xml = (s: string) => s.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

function column(i: number): string {
  return i < 26 ? String.fromCharCode(65 + i) : column(Math.floor(i / 26) - 1) + column(i % 26)
}

const HEAD = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
const REL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const MAIN = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
const TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml'

function worksheet(rows: SheetRow[], widths: number[]): string {
  const data = rows.map((r, y) => {
    const cells = r.cells.map((c, x) => {
      const ref = `${column(x)}${y + 1}`
      const bold = r.bold ? 1 : 0
      if (c == null) return ''
      if (typeof c === 'string') return `<c r="${ref}" s="${bold}" t="inlineStr"><is><t xml:space="preserve">${xml(c)}</t></is></c>`
      if (typeof c === 'number') return `<c r="${ref}" s="${2 + bold}"><v>${c}</v></c>`
      return `<c r="${ref}" s="${4 + bold}"><v>${c.pct}</v></c>`
    })
    return `<row r="${y + 1}">${cells.join('')}</row>`
  })
  const cols = widths.map((w, i) => `<col min="${i + 1}" max="${i + 1}" width="${w}" customWidth="1"/>`).join('')
  return `${HEAD}<worksheet xmlns="${MAIN}"><cols>${cols}</cols><sheetData>${data.join('')}</sheetData>` +
    '<pageMargins left="0.4" right="0.4" top="0.5" bottom="0.5" header="0.3" footer="0.3"/><pageSetup paperSize="9" orientation="landscape" fitToHeight="0"/></worksheet>'
}

/** Styles: text, amount (#,##0.00) and share (0.00 %), each plain then bold. */
const STYLES = `${HEAD}<styleSheet xmlns="${MAIN}">` +
  '<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>' +
  '<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>' +
  '<borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="6">' +
  [0, 4, 10].flatMap((format) => [0, 1].map((font) => `<xf numFmtId="${format}" fontId="${font}" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>`)).join('') +
  '</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>'

export function toXlsx(rows: SheetRow[], sheetName: string, widths: number[]): Uint8Array {
  const name = xml(sheetName.replace(/[\\/?*[\]:]/g, '-').slice(0, 31))
  return zip({
    '[Content_Types].xml': `${HEAD}<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">` +
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>' +
      `<Override PartName="/xl/workbook.xml" ContentType="${TYPE}.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="${TYPE}.worksheet+xml"/>` +
      `<Override PartName="/xl/styles.xml" ContentType="${TYPE}.styles+xml"/></Types>`,
    '_rels/.rels': `${HEAD}<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="${REL}/officeDocument" Target="xl/workbook.xml"/></Relationships>`,
    'xl/workbook.xml': `${HEAD}<workbook xmlns="${MAIN}" xmlns:r="${REL}"><sheets><sheet name="${name}" sheetId="1" r:id="rId1"/></sheets></workbook>`,
    'xl/_rels/workbook.xml.rels': `${HEAD}<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">` +
      `<Relationship Id="rId1" Type="${REL}/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="${REL}/styles" Target="styles.xml"/></Relationships>`,
    'xl/styles.xml': STYLES,
    'xl/worksheets/sheet1.xml': worksheet(rows, widths),
  })
}

const CRC = Array.from({ length: 256 }, (_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c >>> 0
})
const crc32 = (data: Uint8Array) => (data.reduce((c, b) => CRC[(c ^ b) & 0xff] ^ (c >>> 8), 0xffffffff) ^ 0xffffffff) >>> 0

/** A zip archive with stored (uncompressed) entries. */
function zip(files: Record<string, string>): Uint8Array {
  const enc = new TextEncoder()
  const bytes: number[] = []
  const directory: number[] = []
  const le = (out: number[], value: number, size: number) => { for (let i = 0; i < size; i++) out.push((value >>> (8 * i)) & 0xff) }
  const append = (out: number[], data: Uint8Array) => { for (const b of data) out.push(b) }
  for (const [path, content] of Object.entries(files)) {
    const name = enc.encode(path)
    const data = enc.encode(content)
    const offset = bytes.length
    // Version, UTF-8 flag, no compression, time 0, date 1980-01-01, CRC, sizes, name and extra lengths.
    const common: number[] = []
    for (const [v, s] of [[20, 2], [0x800, 2], [0, 2], [0, 2], [0x21, 2], [crc32(data), 4], [data.length, 4], [data.length, 4], [name.length, 2], [0, 2]]) le(common, v, s)
    le(bytes, 0x04034b50, 4)
    bytes.push(...common)
    append(bytes, name)
    append(bytes, data)
    le(directory, 0x02014b50, 4)
    le(directory, 20, 2)
    directory.push(...common)
    // Comment length, disk, internal and external attributes, offset of the entry.
    for (const [v, s] of [[0, 2], [0, 2], [0, 2], [0, 4], [offset, 4]]) le(directory, v, s)
    append(directory, name)
  }
  const start = bytes.length
  const count = Object.keys(files).length
  for (const b of directory) bytes.push(b)
  for (const [v, s] of [[0x06054b50, 4], [0, 2], [0, 2], [count, 2], [count, 2], [directory.length, 4], [start, 4], [0, 2]]) le(bytes, v, s)
  return new Uint8Array(bytes)
}

export function download(name: string, data: string | Uint8Array, type: string) {
  const url = URL.createObjectURL(new Blob([data as BlobPart], { type }))
  const a = document.createElement('a')
  a.href = url
  a.download = name
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}
