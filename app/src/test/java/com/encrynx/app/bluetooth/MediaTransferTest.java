package com.encrynx.app.bluetooth;

import com.encrynx.app.security.Codec;

import org.junit.Test;

import java.security.SecureRandom;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MediaTransferTest {

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private static MediaTransfer.Incoming incomingFor(byte[] data) {
        return new MediaTransfer.Incoming("m1", MediaTransfer.KIND_IMAGE, "image/jpeg", data.length,
                MediaTransfer.chunkCount(data.length), Codec.sha256(data), 0, "2026-11-30T10:00:00Z");
    }

    @Test
    public void photoRoundTripsInOrder() {
        byte[] data = random(300_000);
        List<byte[]> chunks = MediaTransfer.split(data);
        assertEquals(MediaTransfer.chunkCount(data.length), chunks.size());
        MediaTransfer.Incoming in = incomingFor(data);
        for (int i = 0; i < chunks.size(); i++) {
            assertEquals(i == chunks.size() - 1, in.accept(i, chunks.get(i)));
        }
        assertArrayEquals(data, in.assemble());
    }

    @Test
    public void chunksMayArriveOutOfOrderAndTwice() {
        byte[] data = random(100_000);
        List<byte[]> chunks = MediaTransfer.split(data);
        MediaTransfer.Incoming in = incomingFor(data);
        for (int i = chunks.size() - 1; i >= 0; i--) {
            in.accept(i, chunks.get(i));
            in.accept(i, chunks.get(i)); // duplicate is harmless
        }
        assertTrue(in.isComplete());
        assertArrayEquals(data, in.assemble());
    }

    @Test
    public void tamperedFileFailsHashCheck() {
        byte[] data = random(50_000);
        List<byte[]> chunks = MediaTransfer.split(data);
        MediaTransfer.Incoming in = incomingFor(data);
        chunks.get(1)[7] ^= 1;
        for (int i = 0; i < chunks.size(); i++) {
            in.accept(i, chunks.get(i));
        }
        try {
            in.assemble();
            fail("tampered file must be rejected");
        } catch (IllegalStateException expected) {
        }
    }

    @Test
    public void incompleteTransferCannotBeAssembled() {
        byte[] data = random(60_000);
        MediaTransfer.Incoming in = incomingFor(data);
        in.accept(0, MediaTransfer.split(data).get(0));
        assertFalse(in.isComplete());
        try {
            in.assemble();
            fail();
        } catch (IllegalStateException expected) {
        }
    }

    @Test
    public void badChunksAreRejected() {
        byte[] data = random(60_000);
        MediaTransfer.Incoming in = incomingFor(data);
        try {
            in.accept(99, new byte[10]);
            fail("index out of range");
        } catch (IllegalArgumentException expected) {
        }
        try {
            in.accept(0, new byte[10]);
            fail("wrong length");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void unsafeMetadataIsRejected() {
        byte[] sha = Codec.sha256(new byte[]{1});
        String[][] bad = {
                {"EXE", "application/octet-stream"},   // unknown kind
                {MediaTransfer.KIND_IMAGE, "image/png"}, // only JPEG photos are accepted
                {MediaTransfer.KIND_VOICE, "image/jpeg"},
        };
        for (String[] b : bad) {
            try {
                new MediaTransfer.Incoming("m", b[0], b[1], 10, 1, sha, 1000, "");
                fail("should reject " + b[0] + " " + b[1]);
            } catch (IllegalArgumentException expected) {
            }
        }
        try {
            new MediaTransfer.Incoming("m", MediaTransfer.KIND_IMAGE, "image/jpeg",
                    MediaTransfer.MAX_FILE_BYTES + 1, MediaTransfer.MAX_CHUNKS + 1, sha, 0, "");
            fail("too large");
        } catch (IllegalArgumentException expected) {
        }
        try {
            new MediaTransfer.Incoming("m", MediaTransfer.KIND_IMAGE, "image/jpeg", 100_000, 1, sha, 0, "");
            fail("chunk count must match the size");
        } catch (IllegalArgumentException expected) {
        }
        try {
            new MediaTransfer.Incoming("m", MediaTransfer.KIND_VOICE, "audio/mp4", 1000, 1, sha, 10 * 60_000, "");
            fail("voice note too long");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void oversizedFilesCannotBeSplit() {
        try {
            MediaTransfer.split(new byte[MediaTransfer.MAX_FILE_BYTES + 1]);
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void labelsReadWell() {
        assertEquals("Photo", MediaTransfer.label(MediaTransfer.KIND_IMAGE, 0));
        assertEquals("Voice note · 0:07", MediaTransfer.label(MediaTransfer.KIND_VOICE, 7_200));
        assertEquals("Voice note · 1:00", MediaTransfer.label(MediaTransfer.KIND_VOICE, 60_000));
    }
}
