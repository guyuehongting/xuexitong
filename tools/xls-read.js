// 极简 CFB(OLE2) + BIFF8 读取器，无第三方依赖。
// 用法：const { readXls } = require("./xls-read"); const cells = readXls(path);
const fs = require("fs");

function readXls(file) {
  const buf = fs.readFileSync(file);
  if (buf.readUInt32LE(0) !== 0xE011CFD0 || buf.readUInt32LE(4) !== 0xE11AB1A1) {
    throw new Error("不是 OLE2 复合文档（可能是 HTML 伪装的 xls）");
  }
  const sectorSize = 1 << buf.readUInt16LE(30);
  const miniSize = 1 << buf.readUInt16LE(32);
  const firstDirSector = buf.readUInt32LE(48);
  const miniCutoff = buf.readUInt32LE(56);
  const firstMiniFat = buf.readUInt32LE(60);
  const nMiniFat = buf.readUInt32LE(64);
  const firstDifat = buf.readUInt32LE(68);
  const nDifat = buf.readUInt32LE(72);
  const secOff = (n) => sectorSize + n * sectorSize;

  let fatSectors = [];
  for (let i = 0; i < 109; i++) {
    const v = buf.readUInt32LE(76 + i * 4);
    if (v === 0xFFFFFFFF) break;
    fatSectors.push(v);
  }
  let d = firstDifat, guard = 0;
  while (d !== 0xFFFFFFFE && d !== 0xFFFFFFFF && nDifat > 0 && guard++ < 1000) {
    const off = secOff(d), per = sectorSize / 4;
    for (let i = 0; i < per - 1; i++) {
      const v = buf.readUInt32LE(off + i * 4);
      if (v !== 0xFFFFFFFF) fatSectors.push(v);
    }
    d = buf.readUInt32LE(off + (per - 1) * 4);
  }
  const fat = [];
  for (const s of fatSectors) {
    const off = secOff(s);
    for (let i = 0; i < sectorSize / 4; i++) fat.push(buf.readUInt32LE(off + i * 4));
  }
  const chainOf = (start) => {
    const out = []; let cur = start, g = 0;
    while (cur !== 0xFFFFFFFE && cur !== 0xFFFFFFFF && g++ < 100000) { out.push(cur); cur = fat[cur]; }
    return out;
  };
  const readChain = (start) =>
    Buffer.concat(chainOf(start).map((s) => buf.subarray(secOff(s), secOff(s) + sectorSize)));

  const dirBuf = readChain(firstDirSector);
  const entries = [];
  for (let i = 0; i * 128 < dirBuf.length; i++) {
    const o = i * 128, nameLen = dirBuf.readUInt16LE(o + 64);
    if (!nameLen) continue;
    entries.push({
      name: dirBuf.subarray(o, o + Math.max(0, nameLen - 2)).toString("utf16le"),
      start: dirBuf.readUInt32LE(o + 116),
      size: dirBuf.readUInt32LE(o + 120),
    });
  }
  const target = entries.find((e) => /^(Workbook|Book)$/i.test(e.name));
  if (!target) throw new Error("找不到 Workbook 流");

  let wb;
  if (target.size < miniCutoff) {
    const miniStream = readChain(entries[0].start);
    const mf = nMiniFat ? readChain(firstMiniFat) : Buffer.alloc(0);
    const miniFat = [];
    for (let i = 0; i < mf.length / 4; i++) miniFat.push(mf.readUInt32LE(i * 4));
    const parts = []; let cur = target.start, g = 0;
    while (cur !== 0xFFFFFFFE && cur !== 0xFFFFFFFF && g++ < 100000) {
      parts.push(miniStream.subarray(cur * miniSize, (cur + 1) * miniSize));
      cur = miniFat[cur];
    }
    wb = Buffer.concat(parts).subarray(0, target.size);
  } else {
    wb = readChain(target.start).subarray(0, target.size);
  }

  const recs = [];
  for (let p = 0; p + 4 <= wb.length;) {
    const id = wb.readUInt16LE(p), len = wb.readUInt16LE(p + 2);
    recs.push({ id, data: wb.subarray(p + 4, p + 4 + len) });
    p += 4 + len;
  }

  const sst = [];
  for (let i = 0; i < recs.length; i++) {
    if (recs[i].id !== 0x00FC) continue;
    const chunks = [{ data: recs[i].data }];
    let j = i + 1;
    while (j < recs.length && recs[j].id === 0x003C) { chunks.push({ data: recs[j].data }); j++; }
    let ci = 0, pos = 8;
    while (ci < chunks.length) {
      while (ci < chunks.length && pos >= chunks[ci].data.length) { ci++; pos = 0; }
      if (ci >= chunks.length) break;
      const cch = chunks[ci].data.readUInt16LE(pos); pos += 2;
      const grbit = chunks[ci].data[pos]; pos += 1;
      let wide = (grbit & 0x01) !== 0;
      const rich = (grbit & 0x08) !== 0, ext = (grbit & 0x04) !== 0;
      let cRun = 0, cbExt = 0;
      if (rich) { cRun = chunks[ci].data.readUInt16LE(pos); pos += 2; }
      if (ext) { cbExt = chunks[ci].data.readUInt32LE(pos); pos += 4; }
      const codes = [];
      for (let k = 0; k < cch; k++) {
        if (pos >= chunks[ci].data.length) {
          ci++; pos = 0;
          if (ci >= chunks.length) break;
          wide = (chunks[ci].data[pos] & 0x01) !== 0; pos += 1;
        }
        if (wide) {
          if (pos + 2 > chunks[ci].data.length) { ci++; pos = 0; if (ci >= chunks.length) break; }
          codes.push(chunks[ci].data.readUInt16LE(pos)); pos += 2;
        } else {
          codes.push(chunks[ci].data[pos]); pos += 1;
        }
      }
      if (rich && ci < chunks.length && pos + 4 * cRun <= chunks[ci].data.length) pos += 4 * cRun;
      if (ext && ci < chunks.length && pos + cbExt <= chunks[ci].data.length) pos += cbExt;
      sst.push(String.fromCharCode(...codes));
    }
    break;
  }

  const rkVal = (rk) => {
    let v;
    if (rk & 0x02) v = (rk >> 2) | 0;
    else { const b = Buffer.alloc(8); b.writeUInt32LE((rk & 0xFFFFFFFC) >>> 0, 4); v = b.readDoubleLE(0); }
    return (rk & 0x01) ? v / 100 : v;
  };

  const cells = [];
  for (const r of recs) {
    const d = r.data;
    if (r.id === 0x00FD && d.length >= 10) {
      cells.push({ row: d.readUInt16LE(0), col: d.readUInt16LE(2), v: sst[d.readUInt32LE(6)] ?? "" });
    } else if (r.id === 0x0203 && d.length >= 14) {
      cells.push({ row: d.readUInt16LE(0), col: d.readUInt16LE(2), v: d.readDoubleLE(6) });
    } else if (r.id === 0x027E && d.length >= 10) {
      cells.push({ row: d.readUInt16LE(0), col: d.readUInt16LE(2), v: rkVal(d.readUInt32LE(6)) });
    } else if (r.id === 0x00BD) {
      const row = d.readUInt16LE(0), c0 = d.readUInt16LE(2), n = (d.length - 6) / 6;
      for (let k = 0; k < n; k++) cells.push({ row, col: c0 + k, v: rkVal(d.readUInt32LE(4 + k * 6 + 2)) });
    } else if (r.id === 0x0204 && d.length >= 8) {
      const cch = d.readUInt16LE(6), wide = d[8] & 1;
      cells.push({
        row: d.readUInt16LE(0), col: d.readUInt16LE(2),
        v: wide ? d.subarray(9, 9 + cch * 2).toString("utf16le") : d.subarray(9, 9 + cch).toString("latin1"),
      });
    }
  }
  return cells;
}

module.exports = { readXls };
