package com.encrynx.app.mesh;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Binary encodings of the payload inside each packet type. Pure Java. */
public final class MeshPayloads {

    private MeshPayloads() {
    }

    /** ANNOUNCE: who I am and how to encrypt to me. */
    public static final class Announce {
        public final String name;
        public final byte[] identityKey;
        public final byte[] meshKey;

        public Announce(String name, byte[] identityKey, byte[] meshKey) {
            this.name = name;
            this.identityKey = identityKey;
            this.meshKey = meshKey;
        }
    }

    /** PUBLIC / DM body. */
    public static final class Chat {
        public final String messageId;
        public final String text;

        public Chat(String messageId, String text) {
            this.messageId = messageId;
            this.text = text;
        }
    }

    /** ACK body: DELIVERED or READ for one message. */
    public static final class Ack {
        public final String messageId;
        public final String state;

        public Ack(String messageId, String state) {
            this.messageId = messageId;
            this.state = state;
        }
    }

    /** GROUP body: which group, its name and members, and the message itself. */
    public static final class GroupChat {
        public final String groupId;
        public final String groupName;
        public final java.util.List<String> members;
        public final String messageId;
        public final String text;

        public GroupChat(String groupId, String groupName, java.util.List<String> members, String messageId,
                         String text) {
            this.groupId = groupId;
            this.groupName = groupName;
            this.members = members;
            this.messageId = messageId;
            this.text = text;
        }
    }

    public static byte[] groupChat(GroupChat g) {
        return write(out -> {
            out.writeUTF(g.groupId);
            out.writeUTF(trim(g.groupName, MeshGroups.MAX_NAME_CHARS));
            out.writeByte(g.members.size());
            for (String m : g.members) {
                out.writeUTF(m);
            }
            out.writeUTF(g.messageId);
            out.writeUTF(g.text);
        });
    }

    public static GroupChat parseGroupChat(byte[] b) {
        return read(b, in -> {
            String id = in.readUTF();
            String name = in.readUTF();
            int n = in.readUnsignedByte();
            if (n > MeshGroups.MAX_MEMBERS) {
                throw new IOException("Too many members");
            }
            java.util.List<String> members = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                members.add(in.readUTF());
            }
            return new GroupChat(id, name, members, in.readUTF(), in.readUTF());
        });
    }

    public static byte[] announce(Announce a) {
        return write(out -> {
            out.writeUTF(trim(a.name, 64));
            writeBytes(out, a.identityKey);
            writeBytes(out, a.meshKey);
        });
    }

    public static Announce parseAnnounce(byte[] b) {
        return read(b, in -> new Announce(in.readUTF(), readBytes(in), readBytes(in)));
    }

    public static byte[] chat(Chat c) {
        return write(out -> {
            out.writeUTF(c.messageId);
            out.writeUTF(c.text);
        });
    }

    public static Chat parseChat(byte[] b) {
        return read(b, in -> new Chat(in.readUTF(), in.readUTF()));
    }

    public static byte[] ack(Ack a) {
        return write(out -> {
            out.writeUTF(a.messageId);
            out.writeUTF(a.state);
        });
    }

    public static Ack parseAck(byte[] b) {
        return read(b, in -> new Ack(in.readUTF(), in.readUTF()));
    }

    // ------------------------------------------------------------------ helpers

    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] write(Writer w) {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            w.write(new DataOutputStream(buf));
            return buf.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** @throws IllegalArgumentException if the payload is malformed. */
    private static <T> T read(byte[] b, Reader<T> r) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            T value = r.read(in);
            if (in.available() != 0) {
                throw new IllegalArgumentException("Trailing bytes");
            }
            return value;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed payload", e);
        }
    }

    private static void writeBytes(DataOutputStream out, byte[] b) throws IOException {
        out.writeShort(b.length);
        out.write(b);
    }

    private static byte[] readBytes(DataInputStream in) throws IOException {
        int len = in.readUnsignedShort();
        if (len > 1024) {
            throw new IOException("Field too large");
        }
        byte[] b = new byte[len];
        in.readFully(b);
        return b;
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
