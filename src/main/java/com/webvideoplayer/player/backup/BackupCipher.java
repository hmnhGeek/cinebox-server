package com.webvideoplayer.player.backup;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * The password lock of a backup file: AES-256-GCM in blocks, under a key made from the password
 * with PBKDF2. Each block is checked before any of it is used, and a file that was changed or cut
 * short is refused.
 *
 * <p>A backup saved without a password uses the same blocks under a key anyone can work out, marked
 * by an iteration count of 0. That protects nothing; it only means a damaged or cut-off file is
 * still noticed.
 *
 * <p>Layout: magic (which carries the version of this layout), salt, iterations, then blocks of
 * {@code last-flag, length, ciphertext}.
 */
final class BackupCipher {

    private static final byte[] MAGIC = "CINEBOX-BACKUP-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final int BLOCK = 64 * 1024;
    private static final int TAG_BITS = 128;
    private static final int ITERATIONS = 600_000;
    private static final int MOST_ITERATIONS = 5_000_000;
    private static final int NO_PASSWORD = 0;

    private BackupCipher() {
    }

    /** A null password saves the file unprotected. */
    static OutputStream encrypt(OutputStream target, char[] password) throws IOException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        int rounds = password == null ? NO_PASSWORD : ITERATIONS;
        byte[] header = ByteBuffer.allocate(MAGIC.length + salt.length + 4)
                .put(MAGIC).put(salt).putInt(rounds).array();
        SecretKey key = password == null ? openKey() : key(password, salt, rounds);
        DataOutputStream out = new DataOutputStream(target);
        out.write(header);

        return new OutputStream() {
            private final byte[] buffer = new byte[BLOCK];
            private int filled;
            private long counter;
            private boolean closed;

            @Override
            public void write(int value) throws IOException {
                write(new byte[]{(byte) value}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                while (length > 0) {
                    if (filled == BLOCK) {
                        block(false);
                    }
                    int take = Math.min(length, BLOCK - filled);
                    System.arraycopy(bytes, offset, buffer, filled, take);
                    filled += take;
                    offset += take;
                    length -= take;
                }
            }

            private void block(boolean last) throws IOException {
                byte[] sealed = run(Cipher.ENCRYPT_MODE, key, counter++, header, last,
                        Arrays.copyOf(buffer, filled));
                out.writeBoolean(last);
                out.writeInt(sealed.length);
                out.write(sealed);
                filled = 0;
            }

            @Override
            public void close() throws IOException {
                if (!closed) {
                    closed = true;
                    block(true);
                    out.close();
                }
            }
        };
    }

    static InputStream decrypt(InputStream source, char[] password) throws IOException {
        DataInputStream in = new DataInputStream(source);
        byte[] header = in.readNBytes(MAGIC.length + 16 + 4);
        if (header.length < MAGIC.length + 20
                || !Arrays.equals(Arrays.copyOf(header, MAGIC.length), MAGIC)) {
            throw new BackupException("This is not a CineBox backup file.");
        }
        byte[] salt = Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + 16);
        int iterations = ByteBuffer.wrap(header, MAGIC.length + 16, 4).getInt();
        if (iterations < NO_PASSWORD || iterations > MOST_ITERATIONS) {
            throw new BackupException("This backup file is damaged.");
        }
        if (iterations != NO_PASSWORD && (password == null || password.length == 0)) {
            throw new BackupException("Enter the backup password.");
        }
        SecretKey key = iterations == NO_PASSWORD ? openKey() : key(password, salt, iterations);

        return new InputStream() {
            private byte[] block = new byte[0];
            private int at;
            private long counter;
            private boolean ended;

            @Override
            public int read() throws IOException {
                return fill() ? block[at++] & 0xff : -1;
            }

            @Override
            public int read(byte[] target, int offset, int length) throws IOException {
                if (length == 0) {
                    return 0;
                }
                if (!fill()) {
                    return -1;
                }
                int take = Math.min(length, block.length - at);
                System.arraycopy(block, at, target, offset, take);
                at += take;
                return take;
            }

            private boolean fill() throws IOException {
                while (at == block.length) {
                    if (ended) {
                        return false;
                    }
                    try {
                        boolean last = in.readBoolean();
                        int length = in.readInt();
                        if (length < TAG_BITS / 8 || length > BLOCK + TAG_BITS / 8) {
                            throw new BackupException("This backup file is damaged.");
                        }
                        byte[] sealed = new byte[length];
                        in.readFully(sealed);
                        boolean first = counter == 0;
                        try {
                            block = run(Cipher.DECRYPT_MODE, key, counter++, header, last, sealed);
                        } catch (BackupException refused) {
                            throw new BackupException(first
                                    ? "Wrong password, or the file is damaged."
                                    : "This backup file is damaged.");
                        }
                        at = 0;
                        ended = last;
                    } catch (EOFException cutShort) {
                        throw new BackupException("This backup file is incomplete.");
                    }
                }
                return true;
            }

            @Override
            public void close() throws IOException {
                in.close();
            }
        };
    }

    /* Not a secret: it is here for anyone to read, as an unprotected file is. */
    private static SecretKey openKey() {
        return new SecretKeySpec(new byte[32], "AES");
    }

    private static SecretKey key(char[] password, byte[] salt, int iterations) throws IOException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(raw, "AES");
        } catch (GeneralSecurityException ex) {
            throw new IOException("Could not prepare the backup password.", ex);
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] run(int mode, SecretKey key, long counter, byte[] header, boolean last,
            byte[] data) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS,
                    ByteBuffer.allocate(12).putInt(0).putLong(counter).array()));
            cipher.updateAAD(header);
            cipher.updateAAD(new byte[]{(byte) (last ? 1 : 0)});
            return cipher.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new BackupException("This backup file is damaged.");
        }
    }
}
