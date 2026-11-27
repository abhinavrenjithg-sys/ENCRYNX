package com.encrynx.app.bluetooth;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Serialization over the RFCOMM byte stream: each frame is a 4-byte big-endian length followed by
 * UTF-8 JSON. Frame size is capped so a malicious peer cannot exhaust memory.
 */
final class FrameIO {

    static final int MAX_FRAME_BYTES = 64 * 1024;

    private FrameIO() {
    }

    static void write(DataOutputStream out, byte[] payload) throws IOException {
        if (payload.length == 0 || payload.length > MAX_FRAME_BYTES) {
            throw new IOException("Frame too large");
        }
        out.writeInt(payload.length);
        out.write(payload);
        out.flush();
    }

    static byte[] read(DataInputStream in) throws IOException {
        int len = in.readInt();
        if (len <= 0 || len > MAX_FRAME_BYTES) {
            throw new IOException("Invalid frame length " + len);
        }
        byte[] buf = new byte[len];
        in.readFully(buf);
        return buf;
    }
}
