package com.encrynx.app.data;

/** Plain data holders returned by {@link EncrynxRepository}. */
public final class Models {

    private Models() {
    }

    /** Pseudo-device used as the receiver of mesh public-room messages. */
    public static final String BROADCAST_ID = "FFFFFFFFFFFFFFFF";
    public static final String TRANSPORT_DIRECT = "DIRECT";
    public static final String TRANSPORT_MESH = "MESH";
    /** Group IDs start with this prefix so they never collide with 16-hex-digit device IDs. */
    public static final String GROUP_PREFIX = "GRP";

    /** Code rooms are stored as conversation "ROOM" + 4-digit code. */
    public static final String ROOM_PREFIX = "ROOM";

    public static boolean isRoomId(String id) {
        return id != null && id.length() == 8 && id.startsWith(ROOM_PREFIX) && id.substring(4).matches("[0-9]{4}");
    }

    public static boolean isGroupId(String id) {
        return id != null && id.startsWith(GROUP_PREFIX);
    }

    /** Delivery states stored in MessageStatus.delivery_state. */
    public static final class State {
        /** Saved locally, not yet written to the Bluetooth link. */
        public static final String PENDING = "PENDING";
        /** Written to the Bluetooth link. Not proof that the peer received it. */
        public static final String SENT = "SENT";
        /** Peer sent an authenticated acknowledgement after storing the message. */
        public static final String DELIVERED = "DELIVERED";
        /** Peer sent an authenticated acknowledgement after displaying the message. */
        public static final String READ = "READ";
        /** Could not be transmitted. */
        public static final String FAILED = "FAILED";
        /** Incoming message, verified and stored, not yet displayed. */
        public static final String RECEIVED = "RECEIVED";

        private State() {
        }

        public static int rank(String s) {
            if (s == null) return -1;
            switch (s) {
                case PENDING:
                case FAILED:
                    return 0;
                case SENT:
                    return 1;
                case DELIVERED:
                case RECEIVED:
                    return 2;
                case READ:
                    return 3;
                default:
                    return -1;
            }
        }
    }

    public static final class PeerDevice {
        public final String deviceId;
        public final String deviceName;
        public final byte[] publicKey;
        public final String createdAt;
        public final String lastSeen;

        public PeerDevice(String deviceId, String deviceName, byte[] publicKey, String createdAt, String lastSeen) {
            this.deviceId = deviceId;
            this.deviceName = deviceName;
            this.publicKey = publicKey;
            this.createdAt = createdAt;
            this.lastSeen = lastSeen;
        }
    }

    public static final class MessageRecord {
        public final String messageId;
        public final String senderId;
        public final String receiverId;
        /** Decrypted text, or null if this device could not decrypt it. */
        public final String text;
        public final String createdAt;
        public final long sequenceNo;
        public final String deliveryState;
        public final String readAt;
        public final String statusUpdatedAt;
        public final boolean outgoing;
        /** {@link #TRANSPORT_DIRECT} or {@link #TRANSPORT_MESH}. */
        public final String transport;
        /** Hops travelled (received mesh messages only), else 0. */
        public final int hopCount;
        /** Null for text, else MediaTransfer.KIND_IMAGE or KIND_VOICE. */
        public final String mediaKind;
        /** Voice note length in ms, else 0. */
        public final long mediaDurationMs;

        public MessageRecord(String messageId, String senderId, String receiverId, String text, String createdAt,
                             long sequenceNo, String deliveryState, String readAt, String statusUpdatedAt,
                             boolean outgoing, String transport, int hopCount, String mediaKind,
                             long mediaDurationMs) {
            this.messageId = messageId;
            this.senderId = senderId;
            this.receiverId = receiverId;
            this.text = text;
            this.createdAt = createdAt;
            this.sequenceNo = sequenceNo;
            this.deliveryState = deliveryState;
            this.readAt = readAt;
            this.statusUpdatedAt = statusUpdatedAt;
            this.outgoing = outgoing;
            this.transport = transport;
            this.hopCount = hopCount;
            this.mediaKind = mediaKind;
            this.mediaDurationMs = mediaDurationMs;
        }

        public boolean hasMedia() {
            return mediaKind != null;
        }

        public boolean isGroup() {
            return isGroupId(receiverId);
        }

        public boolean isMesh() {
            return TRANSPORT_MESH.equals(transport);
        }

        public boolean isPublicRoom() {
            return BROADCAST_ID.equals(receiverId);
        }
    }

    /** A mesh group chat: a name and its member device IDs (including this phone). */
    public static final class ChatGroup {
        public final String groupId;
        public final String name;
        public final java.util.List<String> members;
        public final String createdBy;

        public ChatGroup(String groupId, String name, java.util.List<String> members, String createdBy) {
            this.groupId = groupId;
            this.name = name;
            this.members = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(members));
            this.createdBy = createdBy;
        }
    }

    public static final class SecurityEvent {
        public final String eventId;
        public final String deviceId;
        public final String eventType;
        public final String eventTime;
        public final String result;
        public final String metadata;

        public SecurityEvent(String eventId, String deviceId, String eventType, String eventTime, String result,
                             String metadata) {
            this.eventId = eventId;
            this.deviceId = deviceId;
            this.eventType = eventType;
            this.eventTime = eventTime;
            this.result = result;
            this.metadata = metadata;
        }
    }

    public static final class LedgerReport {
        public final boolean intact;
        public final int entries;
        public final String problem;

        public LedgerReport(boolean intact, int entries, String problem) {
            this.intact = intact;
            this.entries = entries;
            this.problem = problem;
        }
    }
}
