package com.gathin.tvhome;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;

/** Checks ZIP record boundaries before ZipFile loads the central directory. */
final class WallpaperPackZip {
    private static final int LOCAL = 0x04034b50;
    private static final int CENTRAL = 0x02014b50;
    private static final int END = 0x06054b50;
    private static final int ZIP64_END = 0x06064b50;
    private static final int ZIP64_LOCATOR = 0x07064b50;
    private static final int DESCRIPTOR = 0x08074b50;
    private static final int HAS_DESCRIPTOR = 8;
    private static final long U32_MAX = 0xffff_ffffL;
    private static final int MAX_CENTRAL = 1 << 20;

    private WallpaperPackZip() {}

    static int check(File archive) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(archive, "r")) {
            Directory dir = directory(file);
            require(dir.count >= 2 && dir.count <= WallpaperFeed.MAX_FILES + 1
                    && dir.length >= 46 * dir.count && dir.length <= MAX_CENTRAL
                    && dir.offset >= 0 && dir.offset == dir.end - dir.length);
            ByteBuffer central = read(file, dir.offset, (int) dir.length);
            List<Entry> entries = new ArrayList<>((int) dir.count);
            for (int i = 0; i < dir.count; i++) entries.add(centralEntry(central));
            require(!central.hasRemaining());

            entries.sort(Comparator.comparingLong(entry -> entry.offset));
            long offset = 0;
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                long next = i + 1 < entries.size() ? entries.get(i + 1).offset : dir.offset;
                require(entry.offset == offset && next > offset && next <= dir.offset);
                checkLocal(file, entry, next);
                offset = next;
            }
            return entries.size();
        }
    }

    private static final class Directory {
        final long count, length, offset, end;

        Directory(long count, long length, long offset, long end) {
            this.count = count;
            this.length = length;
            this.offset = offset;
            this.end = end;
        }
    }

    private static Directory directory(RandomAccessFile file) throws IOException {
        int tailLength = (int) Math.min(file.length(), 22 + 65535);
        long start = file.length() - tailLength;
        ByteBuffer tail = read(file, start, tailLength);
        for (int at = tailLength - 22; at >= 0; at--) {
            if (tail.getInt(at) != END || (tail.getShort(at + 20) & 0xffff) != tailLength - at - 22) {
                continue;
            }
            ((Buffer) tail).position(at + 4);
            require(u16(tail) == 0 && u16(tail) == 0);
            int onDisk = u16(tail);
            int count = u16(tail);
            long length = u32(tail);
            long offset = u32(tail);
            long end = start + at;
            require(onDisk == count);
            if (count == 0xffff || length == U32_MAX || offset == U32_MAX || offset + length != end) {
                return zip64Directory(file, count, length, offset, end);
            }
            return new Directory(count, length, offset, end);
        }
        throw invalid();
    }

    private static Directory zip64Directory(RandomAccessFile file, int count, long length, long offset,
                                            long end) throws IOException {
        long locatorAt = end - 20;
        require(locatorAt >= 56);
        ByteBuffer locator = read(file, locatorAt, 20);
        require(locator.getInt() == ZIP64_LOCATOR && u32(locator) == 0);
        long recordAt = locator.getLong();
        require(u32(locator) == 1 && recordAt >= 0 && recordAt <= locatorAt - 56);
        ByteBuffer record = read(file, recordAt, 56);
        require(record.getInt() == ZIP64_END && record.getLong() == locatorAt - recordAt - 12);
        ((Buffer) record).position(16);
        require(u32(record) == 0 && u32(record) == 0);
        long totalOnDisk = record.getLong();
        long total = record.getLong();
        long length64 = record.getLong();
        long offset64 = record.getLong();
        require(totalOnDisk == total && (count == 0xffff || count == total)
                && (length == U32_MAX || length == length64)
                && (offset == U32_MAX || offset == offset64));
        return new Directory(total, length64, offset64, recordAt);
    }

    private static final class Entry {
        final int flags, method;
        final long crc, compressed, size, offset;
        final byte[] name;

        Entry(int flags, int method, long crc, long compressed, long size, long offset, byte[] name) {
            this.flags = flags;
            this.method = method;
            this.crc = crc;
            this.compressed = compressed;
            this.size = size;
            this.offset = offset;
            this.name = name;
        }
    }

    private static Entry centralEntry(ByteBuffer central) throws IOException {
        require(central.remaining() >= 46 && central.getInt() == CENTRAL);
        central.getInt(); // Versions made by and needed to extract.
        int flags = u16(central);
        int method = u16(central);
        central.getInt(); // DOS time and date.
        long crc = u32(central);
        long compressed = u32(central);
        long size = u32(central);
        int nameLength = u16(central);
        int extraLength = u16(central);
        int commentLength = u16(central);
        require(u16(central) == 0);
        central.getShort(); // Internal attributes.
        long attributes = u32(central);
        long offset = u32(central);
        int type = (int) ((attributes >>> 16) & 0170000);
        require((attributes & 0x10) == 0 && (type == 0 || type == 0100000));
        require((flags & ~0x080e) == 0 && (method == ZipEntry.STORED || method == ZipEntry.DEFLATED));
        require(nameLength > 0 && nameLength <= 192 && central.remaining() >= nameLength + extraLength + commentLength);
        byte[] name = new byte[nameLength];
        central.get(name);
        long[] values = zip64Values(central, extraLength, size, compressed, offset);
        ((Buffer) central).position(central.position() + extraLength + commentLength);
        require(values[0] > 0 && values[0] <= WallpaperFeed.MAX_VIDEO && values[1] > 0
                && (method != ZipEntry.STORED || values[0] == values[1]));
        return new Entry(flags, method, crc, values[1], values[0], values[2], name);
    }

    private static void checkLocal(RandomAccessFile file, Entry entry, long end) throws IOException {
        require(end - entry.offset >= 30 + entry.name.length);
        ByteBuffer local = read(file, entry.offset, 30 + entry.name.length);
        require(local.getInt() == LOCAL);
        local.getShort(); // Version needed to extract.
        require(u16(local) == entry.flags && u16(local) == entry.method);
        local.getInt(); // DOS time and date.
        long crc = u32(local);
        long compressed = u32(local);
        long size = u32(local);
        require(u16(local) == entry.name.length);
        int extraLength = u16(local);
        byte[] localName = new byte[entry.name.length];
        local.get(localName);
        require(Arrays.equals(entry.name, localName));

        long extraAt = entry.offset + local.capacity();
        long dataAt = extraAt + extraLength;
        require(dataAt <= end && entry.compressed <= end - dataAt);
        long dataEnd = dataAt + entry.compressed;
        if ((entry.flags & HAS_DESCRIPTOR) != 0) {
            checkDescriptor(file, entry, dataEnd, end - dataEnd);
        } else {
            require(dataEnd == end && crc == entry.crc);
            if (size == U32_MAX || compressed == U32_MAX) {
                ByteBuffer extra = read(file, extraAt, extraLength);
                long[] values = zip64Values(extra, extraLength, size, compressed);
                size = values[0];
                compressed = values[1];
            }
            require(size == entry.size && compressed == entry.compressed);
        }
    }

    private static void checkDescriptor(RandomAccessFile file, Entry entry, long start, long length)
            throws IOException {
        require(length == 12 || length == 16 || length == 20 || length == 24);
        ByteBuffer descriptor = read(file, start, (int) length);
        if (length == 16 || length == 24) require(descriptor.getInt() == DESCRIPTOR);
        require(u32(descriptor) == entry.crc);
        boolean zip64 = length >= 20;
        require((zip64 ? descriptor.getLong() : u32(descriptor)) == entry.compressed
                && (zip64 ? descriptor.getLong() : u32(descriptor)) == entry.size);
    }

    private static long[] zip64Values(ByteBuffer source, int length, long... values) throws IOException {
        int required = 0;
        for (long value : values) if (value == U32_MAX) required += 8;
        if (required == 0) return values;
        ByteBuffer extra = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        ((Buffer) extra).limit(source.position() + length);
        while (extra.remaining() >= 4) {
            int kind = u16(extra);
            int bytes = u16(extra);
            require(extra.remaining() >= bytes);
            if (kind == 1) {
                require(bytes >= required);
                for (int i = 0; i < values.length; i++) {
                    if (values[i] == U32_MAX) {
                        values[i] = extra.getLong();
                        require(values[i] >= 0);
                    }
                }
                return values;
            }
            ((Buffer) extra).position(extra.position() + bytes);
        }
        throw invalid();
    }

    private static ByteBuffer read(RandomAccessFile file, long position, int length) throws IOException {
        byte[] data = new byte[length];
        file.seek(position);
        file.readFully(data);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int u16(ByteBuffer buffer) {
        return buffer.getShort() & 0xffff;
    }

    private static long u32(ByteBuffer buffer) {
        return buffer.getInt() & U32_MAX;
    }

    private static void require(boolean valid) throws ZipException {
        if (!valid) throw invalid();
    }

    private static ZipException invalid() {
        return new ZipException("壁纸包 ZIP 结构无效");
    }
}
