package com.encrynx.app.security;

/**
 * Hash function for the tamper-evident ledger. Each entry's hash covers the previous entry's hash,
 * so editing, deleting or reordering any earlier row breaks every later link.
 * Plaintext message contents are never part of the ledger; only digests are.
 */
public final class LedgerHasher {

    private LedgerHasher() {
    }

    public static byte[] entryHash(byte[] previousHash, String entryId, String eventType,
                                   String createdAt, byte[] subjectDigest) {
        return Codec.sha256Framed(
                Codec.utf8("ENCRYNX-LEDGER-v1"),
                previousHash,
                Codec.utf8(entryId),
                Codec.utf8(eventType),
                Codec.utf8(createdAt),
                subjectDigest);
    }
}
