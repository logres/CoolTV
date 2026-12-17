import * as zlib from 'node:zlib';

const nativeCrc32 = zlib.crc32;
const maxZip32 = 0xffffffff;
const utf8Flag = 0x0800;
const dosDate = 0x0021; // 1980-01-01, the earliest representable ZIP timestamp.

function makeCrcTable() {
  return Uint32Array.from({ length: 256 }, (_, byte) => {
    for (let bit = 0; bit < 8; bit++) byte = (byte >>> 1) ^ ((byte & 1) && 0xedb88320);
    return byte >>> 0;
  });
}

// zlib.crc32 arrived in Node 22.2. The fallback also supports Node 22.0 and 22.1.
const table = nativeCrc32 ? null : makeCrcTable();
export function crc32(buffer, previous = 0) {
  if (nativeCrc32) return nativeCrc32(buffer, previous);
  let crc = (previous ^ maxZip32) >>> 0;
  for (const byte of buffer) crc = (crc >>> 8) ^ table[(crc ^ byte) & 0xff];
  return (crc ^ maxZip32) >>> 0;
}

export async function writeChunk(handle, bytes) {
  for (let offset = 0; offset < bytes.length;) {
    const written = await handle.write(bytes, offset, bytes.length - offset, null);
    if (!written.bytesWritten) throw Error('无法写入导出文件');
    offset += written.bytesWritten;
  }
}

export function planZip(entries) {
  let localBytes = 0;
  let directoryBytes = 0;
  const rows = entries.map(entry => {
    const name = Buffer.from(entry.key, 'utf8');
    const offset = localBytes;
    localBytes += 30 + name.length + entry.bytes;
    directoryBytes += 46 + name.length;
    return { ...entry, name, offset };
  });
  const size = localBytes + directoryBytes + 22;
  if (size >= maxZip32 || rows.length >= 0xffff) {
    throw Error('.cooltv ZIP32 包必须小于 4 GiB。请拆分图库或使用 export');
  }
  return { rows, localBytes, directoryBytes, size };
}

function localHeader(row) {
  const header = Buffer.alloc(30);
  header.writeUInt32LE(0x04034b50, 0);
  header.writeUInt16LE(20, 4);
  header.writeUInt16LE(utf8Flag, 6);
  header.writeUInt16LE(dosDate, 12);
  header.writeUInt32LE(row.crc, 14);
  header.writeUInt32LE(row.bytes, 18);
  header.writeUInt32LE(row.bytes, 22);
  header.writeUInt16LE(row.name.length, 26);
  return header;
}

function directoryHeader(row) {
  const header = Buffer.alloc(46);
  header.writeUInt32LE(0x02014b50, 0);
  header.writeUInt16LE(20, 4);
  header.writeUInt16LE(20, 6);
  header.writeUInt16LE(utf8Flag, 8);
  header.writeUInt16LE(dosDate, 14);
  header.writeUInt32LE(row.crc, 16);
  header.writeUInt32LE(row.bytes, 20);
  header.writeUInt32LE(row.bytes, 24);
  header.writeUInt16LE(row.name.length, 28);
  header.writeUInt32LE(row.offset, 42);
  return header;
}

export async function writeZip(handle, plan, writeEntry) {
  for (const row of plan.rows) {
    await writeChunk(handle, Buffer.concat([localHeader(row), row.name]));
    await writeEntry(row);
  }
  for (const row of plan.rows) {
    await writeChunk(handle, Buffer.concat([directoryHeader(row), row.name]));
  }
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(plan.rows.length, 8);
  end.writeUInt16LE(plan.rows.length, 10);
  end.writeUInt32LE(plan.directoryBytes, 12);
  end.writeUInt32LE(plan.localBytes, 16);
  await writeChunk(handle, end);
}
