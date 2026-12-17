package com.gathin.tvhome;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

/** Keeps the accepted ETag and the checked payload in one atomic, private file. */
final class CloudIconCache {
    private static final int MAGIC = 0x54494331;
    private static final int DIGEST_BYTES = 32;
    private static final Pattern ETAG = Pattern.compile("\"[0-9A-Za-z_-]{1,128}\"");

    final String etag;
    final byte[] bytes;

    CloudIconCache(String etag, byte[] bytes) {
        this.etag = etag;
        this.bytes = bytes;
    }

    static boolean validObject(String etag, long size) {
        return size > 0 && size <= CloudIconCatalog.MAX_BYTES && etag != null && ETAG.matcher(etag).matches();
    }

    static CloudIconCache read(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("icon cache version");
            String etag = in.readUTF();
            int size = in.readInt();
            if (!validObject(etag, size)) throw new IOException("icon cache header");
            byte[] bytes = new byte[size];
            in.readFully(bytes);
            byte[] expected = new byte[DIGEST_BYTES];
            in.readFully(expected);
            if (in.read() != -1 || !MessageDigest.isEqual(expected, digest(bytes))) {
                throw new IOException("icon cache integrity");
            }
            return new CloudIconCache(etag, bytes);
        }
    }

    void write(File file) throws IOException {
        if (!validObject(etag, bytes.length)) throw new IOException("icon cache header");
        File next = new File(file.getParentFile(), file.getName() + ".next");
        try {
            try (FileOutputStream raw = new FileOutputStream(next);
                 DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw))) {
                out.writeInt(MAGIC);
                out.writeUTF(etag);
                out.writeInt(bytes.length);
                out.write(bytes);
                out.write(digest(bytes));
                out.flush();
                raw.getFD().sync();
            }
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (next.isFile()) next.delete();
        }
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
