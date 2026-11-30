package com.encrynx.app.security;

import android.content.Context;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * Stores photos and voice notes encrypted at rest, in the app's private storage.
 *
 * <p>Each file is sealed with the same Keystore AES-256-GCM key as message text
 * ({@link LocalVault}), bound to its message ID, so a file cannot be swapped onto another
 * message. Decrypted bytes only ever live in memory (or, for playback, in a temporary file that is
 * deleted straight after use).</p>
 */
public final class MediaVault {

    private static final int FORMAT_VERSION = 1;

    private final File dir;
    private final LocalVault vault;

    public MediaVault(Context context, LocalVault vault) {
        this.dir = new File(context.getFilesDir(), "media");
        this.vault = vault;
    }

    private static byte[] aad(String messageId) {
        return Codec.utf8("ENCRYNX-MEDIA-v1|" + messageId);
    }

    private File fileFor(String messageId) {
        // Message IDs are UUIDs; keep only safe characters for the file name.
        return new File(dir, messageId.replaceAll("[^A-Za-z0-9-]", "_") + ".enc");
    }

    public synchronized void save(String messageId, byte[] plain) throws IOException, GeneralSecurityException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not create media folder");
        }
        LocalVault.Sealed sealed = vault.seal(plain, aad(messageId));
        File tmp = new File(dir, fileFor(messageId).getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(tmp))) {
            out.writeInt(FORMAT_VERSION);
            out.writeInt(sealed.nonce.length);
            out.write(sealed.nonce);
            out.writeInt(sealed.ciphertext.length);
            out.write(sealed.ciphertext);
        }
        if (!tmp.renameTo(fileFor(messageId))) {
            tmp.delete();
            throw new IOException("Could not save media file");
        }
    }

    /** @return the decrypted bytes, or null if the file is missing */
    public synchronized byte[] load(String messageId) throws IOException, GeneralSecurityException {
        File f = fileFor(messageId);
        if (!f.exists()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            if (in.readInt() != FORMAT_VERSION) {
                throw new IOException("Unknown media file format");
            }
            int nonceLen = in.readInt();
            if (nonceLen <= 0 || nonceLen > 32) {
                throw new IOException("Corrupt media file");
            }
            byte[] nonce = new byte[nonceLen];
            in.readFully(nonce);
            int ctLen = in.readInt();
            if (ctLen <= 0 || ctLen > 8 * 1024 * 1024) {
                throw new IOException("Corrupt media file");
            }
            byte[] ct = new byte[ctLen];
            in.readFully(ct);
            return vault.open(ct, nonce, aad(messageId));
        }
    }

    public synchronized void delete(String messageId) {
        //noinspection ResultOfMethodCallIgnored
        fileFor(messageId).delete();
    }
}
