package com.encrynx.app.mesh;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.security.Codec;
import com.encrynx.app.security.IdentityCrypto;
import com.encrynx.app.security.IdentityManager;

import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * ENCRYNX BLE mesh transport.
 *
 * <p>Every phone is both a GATT <b>peripheral</b> (advertises the ENCRYNX service; nearby phones
 * write packets to its characteristic and subscribe to notifications) and a GATT <b>central</b>
 * (scans for the service and connects to up to {@link #MAX_CLIENT_LINKS} phones). Each BLE
 * connection is a "link". Packets are fragmented to the link's MTU.</p>
 *
 * <p>Routing is a controlled flood: each accepted packet is processed locally if relevant and
 * relayed to every other link while its TTL allows ({@link MeshRouter}). Signatures are checked
 * before relaying, so forged packets do not spread.</p>
 *
 * <p>All Bluetooth state is touched only on one background thread ({@link #h}); UI callbacks are
 * posted to the main thread.</p>
 */
@SuppressLint("MissingPermission")
public final class BleMeshService {

    public interface Listener {
        void onMeshStatusChanged();

        /** conversationId is a peer device ID, or {@link Models#BROADCAST_ID} for the public room. */
        void onMeshConversationChanged(String conversationId);

        void onMeshError(String message);
    }

    /** A peer learnt from a verified ANNOUNCE. */
    public static final class MeshPeer {
        public final String deviceId;
        public volatile String name;
        public final byte[] identityKey;
        public volatile byte[] meshKey;
        public volatile long lastSeen;
        public volatile int hops;

        MeshPeer(String deviceId, String name, byte[] identityKey, byte[] meshKey) {
            this.deviceId = deviceId;
            this.name = name;
            this.identityKey = identityKey;
            this.meshKey = meshKey;
        }
    }

    public static final UUID SERVICE_UUID = UUID.fromString("5c1b9e0a-7d2f-4e8b-a3c6-0f9d8e7b6a51");
    public static final UUID PACKET_CHAR_UUID = UUID.fromString("5c1b9e0b-7d2f-4e8b-a3c6-0f9d8e7b6a51");
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public static final int MAX_TEXT_CHARS = 1000;
    private static final int MAX_CLIENT_LINKS = 6;
    private static final int REQUESTED_MTU = 517;
    /** How often the power plan is re-checked (scan mode, duty cycle). */
    private static final long POWER_TICK_MS = 5_000;
    public static final long PEER_TIMEOUT_MS = 75_000;
    private static final String TAG = "EncrynxMesh";

    private final Context ctx;
    private final IdentityManager identity;
    private final EncrynxRepository repo;
    private final MeshStaticKey meshKey;
    private final MeshRouter router = new MeshRouter();
    private final Handler h;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private final Map<String, ClientLink> clients = new ConcurrentHashMap<>();
    private final Map<String, ServerLink> serverLinks = new ConcurrentHashMap<>();
    private final Map<String, Boolean> connecting = new ConcurrentHashMap<>();
    private final Map<String, MeshPeer> peers = new ConcurrentHashMap<>();
    private final ArrayDeque<Object[]> serverQueue = new ArrayDeque<>();

    private volatile boolean running;
    private volatile boolean advertising;
    private volatile boolean scanning;
    private volatile String advertiseProblem;
    private boolean serverBusy;
    private int fragmentCounter;
    private long lastAnnounceAt;

    // Battery (Phase 1): see MeshPowerPolicy.
    private volatile boolean foreground = true;
    private volatile com.encrynx.app.data.RoomMembership rooms;
    private volatile com.encrynx.app.data.IncomingMessageListener incomingListener;
    private volatile long lastActivityAt;
    private MeshPowerPolicy.ScanMode scanMode;
    private long dutyCycleStartedAt;
    private BluetoothAdapter scanAdapter;

    private BluetoothGattServer server;
    private BluetoothGattCharacteristic serverChar;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothLeScanner scanner;

    public BleMeshService(Context context, IdentityManager identity, EncrynxRepository repo, MeshStaticKey meshKey) {
        this.ctx = context.getApplicationContext();
        this.identity = identity;
        this.repo = repo;
        this.meshKey = meshKey;
        HandlerThread t = new HandlerThread("encrynx-mesh");
        t.start();
        h = new Handler(t.getLooper());
    }

    // ================================================================== public API

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isAdvertising() {
        return advertising;
    }

    public boolean isScanning() {
        return scanning;
    }

    /** Null when advertising works; otherwise a human-readable reason. */
    public String advertiseProblem() {
        return advertiseProblem;
    }

    public int linkCount() {
        int n = 0;
        for (ClientLink c : clients.values()) if (c.ready) n++;
        for (ServerLink s : serverLinks.values()) if (s.subscribed) n++;
        return n;
    }

    /** Peers heard from recently, nearest first. */
    public List<MeshPeer> reachablePeers() {
        long now = System.currentTimeMillis();
        List<MeshPeer> out = new ArrayList<>();
        for (MeshPeer p : peers.values()) {
            if (now - p.lastSeen <= PEER_TIMEOUT_MS) out.add(p);
        }
        Collections.sort(out, (a, b) -> a.hops != b.hops ? Integer.compare(a.hops, b.hops) : a.name.compareToIgnoreCase(b.name));
        return out;
    }

    public MeshPeer reachablePeer(String deviceId) {
        MeshPeer p = peers.get(deviceId);
        return p != null && System.currentTimeMillis() - p.lastSeen <= PEER_TIMEOUT_MS ? p : null;
    }

    public void start() {
        h.post(this::startInternal);
    }

    public void setIncomingListener(com.encrynx.app.data.IncomingMessageListener l) {
        incomingListener = l;
    }

    private void notifyIncoming(String conversationId, String senderId, String text) {
        com.encrynx.app.data.IncomingMessageListener l = incomingListener;
        if (l != null) main.post(() -> l.onIncomingMessage(conversationId, senderId, text, false));
    }

    public void setRooms(com.encrynx.app.data.RoomMembership rooms) {
        this.rooms = rooms;
    }

    /** Sends a message to a 4-digit code room (signed, encrypted with the room key, broadcast). */
    public void sendRoom(final String code, final String text) {
        h.post(() -> {
            String roomId = MeshRooms.conversationId(code);
            String id = UUID.randomUUID().toString();
            long ts = System.currentTimeMillis();
            String me = identity.deviceId();
            if (!repo.storeOutgoing(id, roomId, text, Codec.formatIso(new Date(ts)), Models.TRANSPORT_MESH)) {
                error("Could not save the message on this phone, so it was not sent.");
                return;
            }
            try {
                MeshPacket header = MeshPacket.create(MeshPacket.TYPE_ROOM, me, MeshPacket.BROADCAST_ID,
                        MeshPacket.newPacketId(), ts, new byte[0]);
                byte[] sealed = MeshRooms.seal(code, MeshPayloads.chat(new MeshPayloads.Chat(id, text)),
                        MeshRooms.aad(header));
                MeshPacket p = signed(MeshPacket.create(MeshPacket.TYPE_ROOM, me, MeshPacket.BROADCAST_ID,
                        header.packetId, ts, sealed));
                noteActivity();
                if (p != null && originate(p) > 0) {
                    repo.markSent(id, 0, Codec.sha256(sealed));
                } else {
                    repo.markFailed(id);
                    error(running ? "No nearby ENCRYNX phones yet — message not sent." : "Mesh is stopped.");
                }
            } catch (GeneralSecurityException e) {
                repo.markFailed(id);
                error("Could not encrypt the message.");
            }
            conversationChanged(roomId);
        });
    }

    /** Called by the app when an ENCRYNX screen is (or is no longer) on screen. */
    public void setForeground(final boolean visible) {
        foreground = visible;
        h.post(this::applyPowerPlan);
    }

    /** Current battery level of the mesh, for the status screen. */
    public MeshPowerPolicy.Level powerLevel() {
        return MeshPowerPolicy.plan(foreground, System.currentTimeMillis(), lastActivityAt).level;
    }

    /** This phone's mesh encryption public key (shown in its QR code). */
    public byte[] meshPublicKey() {
        return meshKey.publicKey();
    }

    /**
     * Registers a peer learnt from a scanned QR code. It becomes reachable when its signed
     * ANNOUNCE arrives; this phone announces itself straight away so the peer finds it quickly.
     */
    public void addKnownPeer(final String deviceId, final String name, final byte[] identityKey, final byte[] peerMeshKey) {
        h.post(() -> {
            MeshPeer existing = peers.get(deviceId);
            if (existing == null) {
                MeshPeer p = new MeshPeer(deviceId, name, identityKey, peerMeshKey);
                p.lastSeen = 0;
                p.hops = MeshPacket.MAX_TTL;
                peers.put(deviceId, p);
            } else if (Arrays.equals(existing.identityKey, identityKey)) {
                existing.meshKey = peerMeshKey;
            }
            if (running) broadcastAnnounce();
            statusChanged();
        });
    }

    public void stop() {
        h.post(this::stopInternal);
    }

    /** Sends a signed, unencrypted message to everyone in the mesh (public room). */
    public void sendPublic(final String text) {
        h.post(() -> {
            String id = UUID.randomUUID().toString();
            long ts = System.currentTimeMillis();
            String me = identity.deviceId();
            if (!repo.storeOutgoing(id, Models.BROADCAST_ID, text, Codec.formatIso(new Date(ts)), Models.TRANSPORT_MESH)) {
                error("Could not save the message on this phone, so it was not sent.");
                return;
            }
            byte[] payload = MeshPayloads.chat(new MeshPayloads.Chat(id, text));
            MeshPacket p = signed(MeshPacket.create(MeshPacket.TYPE_PUBLIC, me, MeshPacket.BROADCAST_ID,
                    MeshPacket.newPacketId(), ts, payload));
            int sentTo = p == null ? 0 : originate(p);
            noteActivity();
            if (sentTo > 0) {
                repo.markSent(id, 0, Codec.sha256(payload));
            } else {
                repo.markFailed(id);
                error(running ? "No nearby ENCRYNX phones yet — message not sent." : "Mesh is stopped.");
            }
            conversationChanged(Models.BROADCAST_ID);
        });
    }

    /** Sends an end-to-end encrypted, signed direct message through the mesh. */
    public void sendDirect(final String peerId, final String text) {
        h.post(() -> {
            MeshPeer peer = reachablePeer(peerId);
            if (peer == null || peer.meshKey == null) {
                error("That device is not reachable on the mesh right now.");
                return;
            }
            String id = UUID.randomUUID().toString();
            long ts = System.currentTimeMillis();
            if (!repo.storeOutgoing(id, peerId, text, Codec.formatIso(new Date(ts)), Models.TRANSPORT_MESH)) {
                error("Could not save the message on this phone, so it was not sent.");
                return;
            }
            try {
                MeshPacket header = MeshPacket.create(MeshPacket.TYPE_DM, identity.deviceId(), peerId,
                        MeshPacket.newPacketId(), ts, new byte[0]);
                byte[] sealed = MeshCrypto.seal(peer.meshKey,
                        MeshPayloads.chat(new MeshPayloads.Chat(id, text)), MeshCrypto.dmAad(header));
                MeshPacket p = signed(MeshPacket.create(MeshPacket.TYPE_DM, header.senderId, peerId,
                        header.packetId, ts, sealed));
                noteActivity();
                if (p != null && originate(p) > 0) {
                    repo.markSent(id, 0, Codec.sha256(sealed));
                } else {
                    repo.markFailed(id);
                    error("No mesh links available — message not sent.");
                }
            } catch (GeneralSecurityException e) {
                Log.w(TAG, "seal failed", e);
                repo.markFailed(id);
                error("Could not encrypt the message.");
            }
            conversationChanged(peerId);
        });
    }

    /**
     * Sends a group message: one end-to-end encrypted, signed copy to every member that is
     * reachable right now. The message is saved once, in the group's conversation.
     */
    public void sendGroup(final String groupId, final String text) {
        h.post(() -> {
            Models.ChatGroup g = repo.getGroup(groupId);
            if (g == null) {
                error("This group no longer exists on this phone.");
                return;
            }
            String me = identity.deviceId();
            List<MeshPeer> targets = new ArrayList<>();
            int others = 0;
            for (String m : g.members) {
                if (m.equals(me)) continue;
                others++;
                MeshPeer p = reachablePeer(m);
                if (p != null && p.meshKey != null) targets.add(p);
            }
            if (targets.isEmpty()) {
                error("No group members are reachable right now — message not sent.");
                return;
            }
            String id = UUID.randomUUID().toString();
            long ts = System.currentTimeMillis();
            if (!repo.storeOutgoing(id, groupId, text, Codec.formatIso(new Date(ts)), Models.TRANSPORT_MESH)) {
                error("Could not save the message on this phone, so it was not sent.");
                return;
            }
            byte[] body = MeshPayloads.groupChat(new MeshPayloads.GroupChat(g.groupId, g.name, g.members, id, text));
            int delivered = 0;
            byte[] firstSealed = null;
            for (MeshPeer peer : targets) {
                try {
                    MeshPacket header = MeshPacket.create(MeshPacket.TYPE_GROUP, me, peer.deviceId,
                            MeshPacket.newPacketId(), ts, new byte[0]);
                    byte[] sealed = MeshCrypto.seal(peer.meshKey, body, MeshCrypto.groupAad(header));
                    MeshPacket p = signed(MeshPacket.create(MeshPacket.TYPE_GROUP, me, peer.deviceId,
                            header.packetId, ts, sealed));
                    if (p != null && originate(p) > 0) {
                        delivered++;
                        if (firstSealed == null) firstSealed = sealed;
                    }
                } catch (GeneralSecurityException e) {
                    Log.w(TAG, "group seal failed", e);
                }
            }
            if (delivered > 0) {
                repo.markSent(id, 0, Codec.sha256(firstSealed));
                if (delivered < others) {
                    error("Sent to " + delivered + " of " + others + " members — the others are not reachable right now.");
                }
            } else {
                repo.markFailed(id);
                error("No mesh links available — message not sent.");
            }
            noteActivity();
            conversationChanged(groupId);
        });
    }

    /** Sends signed READ receipts for direct messages the user has now seen. */
    public void sendReadReceipts(final String peerId, final List<String> messageIds) {
        if (messageIds.isEmpty() || Models.BROADCAST_ID.equals(peerId) || Models.isGroupId(peerId)
                || Models.isRoomId(peerId)) {
            return;
        }
        h.post(() -> {
            for (String id : messageIds) {
                sendAck(peerId, id, Models.State.READ);
            }
        });
    }

    // ================================================================== lifecycle

    private void startInternal() {
        if (running) {
            return;
        }
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null) {
            error("This phone does not support Bluetooth.");
            return;
        }
        if (!a.isEnabled()) {
            error("Turn on Bluetooth to start the mesh.");
            return;
        }
        try {
            server = bm.openGattServer(ctx, serverCallback);
            if (server == null) {
                error("Could not open the Bluetooth GATT server.");
                return;
            }
            BluetoothGattService svc = new BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            serverChar = new BluetoothGattCharacteristic(PACKET_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE
                            | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                            | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            serverChar.addDescriptor(new BluetoothGattDescriptor(CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
            svc.addCharacteristic(serverChar);
            running = true;
            server.addService(svc); // advertising starts in onServiceAdded
            scanAdapter = a;
            dutyCycleStartedAt = System.currentTimeMillis();
            startScanning(a);
            repo.logSecurityEvent(null, "MESH", "STARTED", "BLE mesh started");
            h.postDelayed(announceTick, 1500);
            h.postDelayed(powerTick, POWER_TICK_MS);
        } catch (SecurityException e) {
            error("Bluetooth permission is missing.");
            stopInternal();
        }
        statusChanged();
    }

    private void stopInternal() {
        boolean wasRunning = running;
        running = false;
        h.removeCallbacks(announceTick);
        h.removeCallbacks(powerTick);
        try {
            if (advertiser != null) advertiser.stopAdvertising(advertiseCallback);
        } catch (RuntimeException ignored) {
        }
        try {
            if (scanner != null && scanning) scanner.stopScan(scanCallback);
        } catch (RuntimeException ignored) {
        }
        advertising = false;
        scanning = false;
        for (ClientLink c : clients.values()) {
            try {
                c.gatt.disconnect();
                c.gatt.close();
            } catch (RuntimeException ignored) {
            }
        }
        clients.clear();
        connecting.clear();
        serverLinks.clear();
        serverQueue.clear();
        serverBusy = false;
        try {
            if (server != null) server.close();
        } catch (RuntimeException ignored) {
        }
        server = null;
        peers.clear();
        if (wasRunning) {
            repo.logSecurityEvent(null, "MESH", "STOPPED", "BLE mesh stopped");
        }
        statusChanged();
    }

    private void startAdvertising() {
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (!running || a == null) {
            return;
        }
        if (!a.isMultipleAdvertisementSupported()) {
            advertiseProblem = "This phone cannot advertise over BLE. It can still join by connecting to other phones.";
            statusChanged();
            return;
        }
        advertiser = a.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            advertiseProblem = "BLE advertising is unavailable.";
            statusChanged();
            return;
        }
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData data = new AdvertiseData.Builder()
                .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                .setIncludeDeviceName(false) // no personal name in plain advertisements
                .build();
        advertiser.startAdvertising(settings, data, advertiseCallback);
    }

    private void startScanning(BluetoothAdapter a) {
        scanner = a.getBluetoothLeScanner();
        if (scanner == null) {
            error("BLE scanning is unavailable.");
            return;
        }
        MeshPowerPolicy.Plan plan = MeshPowerPolicy.plan(foreground, System.currentTimeMillis(), lastActivityAt);
        List<ScanFilter> filters = Collections.singletonList(
                new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE_UUID)).build());
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(plan.scanMode == MeshPowerPolicy.ScanMode.BALANCED
                        ? ScanSettings.SCAN_MODE_BALANCED : ScanSettings.SCAN_MODE_LOW_POWER)
                .build();
        scanner.startScan(filters, settings, scanCallback);
        scanMode = plan.scanMode;
        scanning = true;
    }

    private void stopScanning() {
        try {
            if (scanner != null && scanning) scanner.stopScan(scanCallback);
        } catch (RuntimeException ignored) {
        }
        scanning = false;
    }

    /** Applies the battery plan: scan mode and, when idle in the background, the scan duty cycle. */
    private void applyPowerPlan() {
        if (!running || scanAdapter == null) return;
        long now = System.currentTimeMillis();
        MeshPowerPolicy.Plan plan = MeshPowerPolicy.plan(foreground, now, lastActivityAt);
        boolean wantOn = !plan.dutyCycleScan || MeshPowerPolicy.scanOnInCycle(now, dutyCycleStartedAt);
        try {
            if (!wantOn) {
                if (scanning) stopScanning();
            } else if (!scanning) {
                startScanning(scanAdapter);
            } else if (scanMode != plan.scanMode) {
                stopScanning();
                startScanning(scanAdapter);
            }
        } catch (SecurityException e) {
            Log.w(TAG, "scan permission lost", e);
        }
        if (!plan.dutyCycleScan) {
            dutyCycleStartedAt = now; // the next idle period starts with a scan
        }
    }

    /** A message was sent or received, or a new peer appeared: stay responsive for a while. */
    private void noteActivity() {
        lastActivityAt = System.currentTimeMillis();
        h.post(this::applyPowerPlan);
    }

    private final Runnable powerTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            applyPowerPlan();
            h.postDelayed(this, POWER_TICK_MS);
        }
    };

    private final Runnable announceTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            // No links means nobody can hear an announcement; skip the signing work.
            if (MeshPowerPolicy.shouldAnnounce(linkCount())) {
                broadcastAnnounce();
            }
            statusChanged(); // refreshes "last seen" / peer timeouts in the UI
            h.postDelayed(this, MeshPowerPolicy.plan(foreground, System.currentTimeMillis(), lastActivityAt)
                    .announceIntervalMs);
        }
    };

    // ================================================================== packet handling

    private void onChunk(Link link, byte[] chunk) {
        byte[] packet = link.reassembler().accept(chunk, System.currentTimeMillis());
        if (packet != null) {
            handlePacket(link, packet);
        }
    }

    private void handlePacket(Link from, byte[] raw) {
        MeshPacket p;
        try {
            p = MeshPacket.decode(raw);
        } catch (IllegalArgumentException e) {
            return; // not an ENCRYNX v1 packet
        }
        String me = identity.deviceId();
        long now = System.currentTimeMillis();

        switch (router.inspect(p, me, now)) {
            case OWN:
            case DUPLICATE:
                return; // normal in a flood
            case STALE:
            case FUTURE:
                repo.logSecurityEvent(knownDevice(p.senderId), "MESH_FRESHNESS_CHECK", "REJECTED",
                        "packet " + p.packetIdHex() + " timestamp outside the freshness window (possible replay)");
                return;
            default:
                break;
        }

        byte[] identityKey = identityKeyFor(p);
        Boolean valid = null;
        if (identityKey != null) {
            valid = IdentityCrypto.deviceIdFor(identityKey).equals(p.senderId)
                    && IdentityCrypto.verify(identityKey, p.signingBytes(), p.signature);
        }
        if (Boolean.FALSE.equals(valid)) {
            // Not marked as seen and not relayed, so a forgery cannot block or poison the real packet.
            repo.logSecurityEvent(knownDevice(p.senderId), "MESH_SIGNATURE_CHECK", "REJECTED",
                    "packet " + p.packetIdHex() + " type " + p.type + " has an invalid signature");
            return;
        }
        router.markSeen(p.packetId, now);

        if (Boolean.TRUE.equals(valid)) {
            deliverLocally(p, identityKey);
        } else if (me.equals(p.recipientId)) {
            repo.logSecurityEvent(null, "MESH_UNKNOWN_SENDER", "IGNORED",
                    "message for this phone from unannounced sender " + p.senderId);
        }

        // Only relay packets whose signature was verified, so unverifiable traffic cannot be flooded.
        if (Boolean.TRUE.equals(valid) && MeshRouter.shouldRelay(p, me)) {
            broadcast(p.withTtl(p.ttl - 1), from);
        }
    }

    /** Identity key from the packet itself (ANNOUNCE) or from what we already know. */
    private byte[] identityKeyFor(MeshPacket p) {
        if (p.type == MeshPacket.TYPE_ANNOUNCE) {
            try {
                return MeshPayloads.parseAnnounce(p.payload).identityKey;
            } catch (IllegalArgumentException e) {
                return new byte[0]; // forces a signature failure
            }
        }
        MeshPeer peer = peers.get(p.senderId);
        if (peer != null) return peer.identityKey;
        PeerDevice d = repo.getDevice(p.senderId);
        return d == null ? null : d.publicKey;
    }

    private String knownDevice(String id) {
        return repo.getDevice(id) != null ? id : null;
    }

    private void deliverLocally(MeshPacket p, byte[] identityKey) {
        String me = identity.deviceId();
        long now = System.currentTimeMillis();
        MeshPeer known = peers.get(p.senderId);
        boolean neverSeen = known == null || known.lastSeen == 0;
        if (known != null && Arrays.equals(known.identityKey, identityKey)) {
            known.lastSeen = now;
            known.hops = p.hops();
        }
        try {
            switch (p.type) {
                case MeshPacket.TYPE_ANNOUNCE: {
                    MeshPayloads.Announce a = MeshPayloads.parseAnnounce(p.payload);
                    String name = a.name.trim().isEmpty() ? "Unknown device" : a.name.trim();
                    if (known != null && !Arrays.equals(known.identityKey, identityKey)) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "MESH_PEER", "REJECTED",
                                "announced identity key differs from the one already known for " + p.senderId);
                        return;
                    }
                    boolean isNew = neverSeen;
                    MeshPeer peer = known == null ? new MeshPeer(p.senderId, name, identityKey, a.meshKey) : known;
                    peer.name = name;
                    peer.meshKey = a.meshKey;
                    peer.lastSeen = now;
                    peer.hops = p.hops();
                    peers.put(p.senderId, peer);
                    if (isNew) {
                        noteActivity();
                        repo.upsertDevice(p.senderId, name, identityKey);
                        repo.logSecurityEvent(p.senderId, "MESH_PEER", "OK",
                                "announce signature verified, " + p.hops() + " hop(s) away");
                        // Introduce ourselves promptly so the new peer can reach us too.
                        if (now - lastAnnounceAt > 3000) broadcastAnnounce();
                    }
                    statusChanged();
                    break;
                }
                case MeshPacket.TYPE_PUBLIC: {
                    if (!p.isBroadcast()) return;
                    MeshPayloads.Chat c = MeshPayloads.parseChat(p.payload);
                    if (repo.messageExists(c.messageId)) return;
                    ensureDevice(p.senderId, identityKey);
                    if (repo.storeIncoming(c.messageId, p.senderId, Models.BROADCAST_ID, clip(c.text),
                            Codec.formatIso(new Date(p.timestamp)), 0, Codec.sha256(p.payload),
                            Models.TRANSPORT_MESH, p.hops())) {
                        noteActivity();
                        conversationChanged(Models.BROADCAST_ID);
                        notifyIncoming(Models.BROADCAST_ID, p.senderId, clip(c.text));
                    }
                    break;
                }
                case MeshPacket.TYPE_DM: {
                    if (!me.equals(p.recipientId)) return;
                    byte[] plain;
                    try {
                        plain = MeshCrypto.open(meshKey.privateKey(), meshKey.publicKey(), p.payload, MeshCrypto.dmAad(p));
                    } catch (GeneralSecurityException e) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "MESH_DECRYPT", "REJECTED",
                                "packet " + p.packetIdHex() + " failed authenticated decryption");
                        return;
                    }
                    MeshPayloads.Chat c = MeshPayloads.parseChat(plain);
                    if (repo.messageExists(c.messageId)) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "DUPLICATE_MESSAGE", "REJECTED", "id=" + c.messageId);
                        return;
                    }
                    ensureDevice(p.senderId, identityKey);
                    if (repo.storeIncoming(c.messageId, p.senderId, me, clip(c.text),
                            Codec.formatIso(new Date(p.timestamp)), 0, Codec.sha256(p.payload),
                            Models.TRANSPORT_MESH, p.hops())) {
                        sendAck(p.senderId, c.messageId, Models.State.DELIVERED);
                        noteActivity();
                        conversationChanged(p.senderId);
                        notifyIncoming(p.senderId, p.senderId, clip(c.text));
                    } else {
                        error("A mesh message arrived but could not be saved on this phone.");
                    }
                    break;
                }
                case MeshPacket.TYPE_GROUP: {
                    if (!me.equals(p.recipientId)) return;
                    byte[] plain;
                    try {
                        plain = MeshCrypto.open(meshKey.privateKey(), meshKey.publicKey(), p.payload, MeshCrypto.groupAad(p));
                    } catch (GeneralSecurityException e) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "MESH_DECRYPT", "REJECTED",
                                "group packet " + p.packetIdHex() + " failed authenticated decryption");
                        return;
                    }
                    MeshPayloads.GroupChat g = MeshPayloads.parseGroupChat(plain);
                    Models.ChatGroup knownGroup = MeshGroups.isValidGroupId(g.groupId) ? repo.getGroup(g.groupId) : null;
                    String reason = MeshGroups.rejectReason(g, p.senderId, me,
                            knownGroup == null ? null : knownGroup.members);
                    if (reason != null) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "MESH_GROUP_CHECK", "REJECTED",
                                "packet " + p.packetIdHex() + ": " + reason);
                        return;
                    }
                    if (repo.messageExists(g.messageId)) {
                        return; // normal: the same message can arrive by more than one route
                    }
                    ensureDevice(p.senderId, identityKey);
                    if (knownGroup == null) {
                        // First message of a group this phone belongs to: remember the group as sent.
                        if (!repo.saveGroup(new Models.ChatGroup(g.groupId, MeshGroups.cleanName(g.groupName),
                                g.members, p.senderId))) {
                            error("A group message arrived but the group could not be saved.");
                            return;
                        }
                        repo.logSecurityEvent(p.senderId, "MESH_GROUP", "JOINED",
                                "added to group " + g.groupId + " by " + p.senderId);
                    }
                    if (repo.storeIncoming(g.messageId, p.senderId, g.groupId, clip(g.text),
                            Codec.formatIso(new Date(p.timestamp)), 0, Codec.sha256(p.payload),
                            Models.TRANSPORT_MESH, p.hops())) {
                        noteActivity();
                        conversationChanged(g.groupId);
                        notifyIncoming(g.groupId, p.senderId, clip(g.text));
                    } else {
                        error("A group message arrived but could not be saved on this phone.");
                    }
                    break;
                }
                case MeshPacket.TYPE_ROOM: {
                    if (!p.isBroadcast() || rooms == null) return;
                    byte[] tag = MeshRooms.tagOf(p.payload);
                    String code = null;
                    if (tag != null) {
                        for (String c : rooms.joined()) {
                            if (Arrays.equals(tag, MeshRooms.tag(c))) {
                                code = c;
                                break;
                            }
                        }
                    }
                    if (code == null) return; // a room this phone has not joined; it is still relayed
                    byte[] plain;
                    try {
                        plain = MeshRooms.open(code, p.payload, MeshRooms.aad(p));
                    } catch (GeneralSecurityException e) {
                        repo.logSecurityEvent(knownDevice(p.senderId), "MESH_DECRYPT", "REJECTED",
                                "room packet " + p.packetIdHex() + " failed authenticated decryption");
                        return;
                    }
                    MeshPayloads.Chat c = MeshPayloads.parseChat(plain);
                    if (repo.messageExists(c.messageId)) return;
                    ensureDevice(p.senderId, identityKey);
                    String roomId = MeshRooms.conversationId(code);
                    if (repo.storeIncoming(c.messageId, p.senderId, roomId, clip(c.text),
                            Codec.formatIso(new Date(p.timestamp)), 0, Codec.sha256(p.payload),
                            Models.TRANSPORT_MESH, p.hops())) {
                        noteActivity();
                        conversationChanged(roomId);
                        notifyIncoming(roomId, p.senderId, clip(c.text));
                    }
                    break;
                }
                case MeshPacket.TYPE_ACK: {
                    if (!me.equals(p.recipientId)) return;
                    MeshPayloads.Ack a = MeshPayloads.parseAck(p.payload);
                    if (repo.applyAck(a.messageId, p.senderId, a.state)) {
                        conversationChanged(p.senderId);
                    }
                    break;
                }
                default:
                    break;
            }
        } catch (IllegalArgumentException e) {
            repo.logSecurityEvent(knownDevice(p.senderId), "MESH_MALFORMED_PAYLOAD", "REJECTED",
                    "packet " + p.packetIdHex());
        }
    }

    private void ensureDevice(String deviceId, byte[] identityKey) {
        if (repo.getDevice(deviceId) == null) {
            MeshPeer peer = peers.get(deviceId);
            repo.upsertDevice(deviceId, peer != null ? peer.name : "Mesh device", identityKey);
        }
    }

    private static String clip(String text) {
        return text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text;
    }

    // ================================================================== sending

    private MeshPacket signed(MeshPacket p) {
        try {
            return p.withSignature(identity.sign(p.signingBytes()));
        } catch (GeneralSecurityException e) {
            Log.e(TAG, "sign failed", e);
            error("Could not sign the packet with this phone's identity key.");
            return null;
        }
    }

    /** Sends a packet that originates here; returns how many links it went out on. */
    private int originate(MeshPacket p) {
        router.markSeen(p.packetId, System.currentTimeMillis());
        return broadcast(p, null);
    }

    private void broadcastAnnounce() {
        MeshPacket p = announcePacket();
        if (p != null) {
            lastAnnounceAt = System.currentTimeMillis();
            originate(p);
        }
    }

    private MeshPacket announcePacket() {
        byte[] payload = MeshPayloads.announce(new MeshPayloads.Announce(
                identity.deviceName(), identity.publicKey(), meshKey.publicKey()));
        return signed(MeshPacket.create(MeshPacket.TYPE_ANNOUNCE, identity.deviceId(), MeshPacket.BROADCAST_ID,
                MeshPacket.newPacketId(), System.currentTimeMillis(), payload));
    }

    private void sendAnnounceTo(Link link) {
        MeshPacket p = announcePacket();
        if (p != null) {
            router.markSeen(p.packetId, System.currentTimeMillis());
            sendPacket(link, p);
        }
    }

    private void sendAck(String peerId, String messageId, String state) {
        MeshPacket p = signed(MeshPacket.create(MeshPacket.TYPE_ACK, identity.deviceId(), peerId,
                MeshPacket.newPacketId(), System.currentTimeMillis(),
                MeshPayloads.ack(new MeshPayloads.Ack(messageId, state))));
        if (p != null) originate(p);
    }

    private int broadcast(MeshPacket p, Link except) {
        int n = 0;
        for (ClientLink c : clients.values()) {
            if (c.ready && c != except) {
                sendPacket(c, p);
                n++;
            }
        }
        for (ServerLink s : serverLinks.values()) {
            if (s.subscribed && s != except) {
                sendPacket(s, p);
                n++;
            }
        }
        return n;
    }

    private void sendPacket(Link link, MeshPacket p) {
        fragmentCounter = (fragmentCounter + 1) & 0xFFFF;
        try {
            link.send(Fragmenter.split(p.encode(), fragmentCounter, link.chunkPayload()));
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "packet too large for link MTU", e);
        }
    }

    // ================================================================== links

    private interface Link {
        int chunkPayload();

        void send(List<byte[]> chunks);

        Fragmenter.Reassembler reassembler();
    }

    /** We are the central: we connected to another phone's GATT server. */
    private final class ClientLink implements Link {
        final String address;
        final BluetoothGatt gatt;
        final Fragmenter.Reassembler reassembler = new Fragmenter.Reassembler();
        final ArrayDeque<byte[]> queue = new ArrayDeque<>();
        BluetoothGattCharacteristic ch;
        int mtu = 23;
        boolean ready;
        boolean writing;

        ClientLink(String address, BluetoothGatt gatt) {
            this.address = address;
            this.gatt = gatt;
        }

        @Override
        public int chunkPayload() {
            return Math.max(20, mtu - 3) - Fragmenter.HEADER;
        }

        @Override
        public void send(List<byte[]> chunks) {
            queue.addAll(chunks);
            pump();
        }

        @Override
        public Fragmenter.Reassembler reassembler() {
            return reassembler;
        }

        void pump() {
            if (writing || !ready || ch == null) return;
            byte[] next = queue.peek();
            if (next == null) return;
            ch.setValue(next);
            ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if (gatt.writeCharacteristic(ch)) {
                queue.poll();
                writing = true;
            } else {
                h.postDelayed(this::pump, 40); // stack busy; retry shortly
            }
        }
    }

    /** We are the peripheral: another phone connected to our GATT server and subscribed. */
    private final class ServerLink implements Link {
        final BluetoothDevice device;
        final Fragmenter.Reassembler reassembler = new Fragmenter.Reassembler();
        int mtu = 23;
        boolean subscribed;

        ServerLink(BluetoothDevice device) {
            this.device = device;
        }

        @Override
        public int chunkPayload() {
            return Math.max(20, mtu - 3) - Fragmenter.HEADER;
        }

        @Override
        public void send(List<byte[]> chunks) {
            for (byte[] c : chunks) serverQueue.add(new Object[]{this, c});
            pumpServer();
        }

        @Override
        public Fragmenter.Reassembler reassembler() {
            return reassembler;
        }
    }

    /** Notifications from our GATT server are sent one at a time (waiting for onNotificationSent). */
    private void pumpServer() {
        while (!serverBusy && server != null) {
            Object[] next = serverQueue.poll();
            if (next == null) return;
            ServerLink link = (ServerLink) next[0];
            if (!link.subscribed || serverLinks.get(link.device.getAddress()) != link) continue;
            serverChar.setValue((byte[]) next[1]);
            try {
                serverBusy = server.notifyCharacteristicChanged(link.device, serverChar, false);
            } catch (RuntimeException e) {
                serverBusy = false;
            }
        }
    }

    private ServerLink serverLink(BluetoothDevice device) {
        ServerLink l = serverLinks.get(device.getAddress());
        if (l == null) {
            l = new ServerLink(device);
            serverLinks.put(device.getAddress(), l);
        }
        return l;
    }

    // ================================================================== Bluetooth callbacks

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            advertising = true;
            advertiseProblem = null;
            statusChanged();
        }

        @Override
        public void onStartFailure(int errorCode) {
            advertising = false;
            advertiseProblem = "BLE advertising failed (code " + errorCode + "). This phone can still connect to others.";
            statusChanged();
        }
    };

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            final BluetoothDevice device = result.getDevice();
            h.post(() -> maybeConnect(device));
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            for (ScanResult r : results) onScanResult(0, r);
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            error("BLE scan failed (code " + errorCode + "). Stop and start the mesh to retry.");
            statusChanged();
        }
    };

    private void maybeConnect(BluetoothDevice device) {
        String addr = device.getAddress();
        if (!running || clients.containsKey(addr) || connecting.containsKey(addr)
                || clients.size() + connecting.size() >= MAX_CLIENT_LINKS) {
            return;
        }
        connecting.put(addr, Boolean.TRUE);
        BluetoothGatt g = device.connectGatt(ctx, false, new ClientCallback(addr), BluetoothDevice.TRANSPORT_LE);
        if (g == null) {
            connecting.remove(addr);
        }
    }

    private final class ClientCallback extends BluetoothGattCallback {
        private final String address;

        ClientCallback(String address) {
            this.address = address;
        }

        @Override
        public void onConnectionStateChange(final BluetoothGatt gatt, final int status, final int newState) {
            h.post(() -> {
                connecting.remove(address);
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS && running) {
                    ClientLink link = new ClientLink(address, gatt);
                    clients.put(address, link);
                    if (!gatt.requestMtu(REQUESTED_MTU)) {
                        gatt.discoverServices();
                    }
                } else {
                    clients.remove(address);
                    try {
                        gatt.close();
                    } catch (RuntimeException ignored) {
                    }
                    statusChanged();
                }
            });
        }

        @Override
        public void onMtuChanged(final BluetoothGatt gatt, final int mtu, final int status) {
            h.post(() -> {
                ClientLink link = clients.get(address);
                if (link == null) return;
                link.mtu = status == BluetoothGatt.GATT_SUCCESS ? mtu : 23;
                gatt.discoverServices();
            });
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt gatt, final int status) {
            h.post(() -> {
                ClientLink link = clients.get(address);
                if (link == null) return;
                BluetoothGattService svc = gatt.getService(SERVICE_UUID);
                BluetoothGattCharacteristic ch = svc == null ? null : svc.getCharacteristic(PACKET_CHAR_UUID);
                BluetoothGattDescriptor cccd = ch == null ? null : ch.getDescriptor(CCCD_UUID);
                if (cccd == null) {
                    gatt.disconnect(); // not an ENCRYNX mesh node
                    return;
                }
                link.ch = ch;
                gatt.setCharacteristicNotification(ch, true);
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                gatt.writeDescriptor(cccd);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, final int status) {
            h.post(() -> {
                ClientLink link = clients.get(address);
                if (link == null) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    link.gatt.disconnect();
                    return;
                }
                link.ready = true;
                sendAnnounceTo(link);
                link.pump();
                statusChanged();
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            h.post(() -> {
                ClientLink link = clients.get(address);
                if (link != null) {
                    link.writing = false;
                    link.pump();
                }
            });
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            // Called on all API levels (Android 13+ forwards its new callback here by default).
            byte[] v = characteristic.getValue();
            if (v == null) return;
            final byte[] chunk = Arrays.copyOf(v, v.length);
            h.post(() -> {
                ClientLink link = clients.get(address);
                if (link != null) onChunk(link, chunk);
            });
        }
    }

    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            h.post(BleMeshService.this::startAdvertising);
        }

        @Override
        public void onConnectionStateChange(final BluetoothDevice device, int status, final int newState) {
            h.post(() -> {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    serverLinks.remove(device.getAddress());
                    statusChanged();
                }
            });
        }

        @Override
        public void onCharacteristicWriteRequest(final BluetoothDevice device, int requestId,
                                                 BluetoothGattCharacteristic characteristic, boolean preparedWrite,
                                                 boolean responseNeeded, int offset, byte[] value) {
            BluetoothGattServer s = server;
            boolean ok = PACKET_CHAR_UUID.equals(characteristic.getUuid()) && !preparedWrite && offset == 0;
            if (responseNeeded && s != null) {
                s.sendResponse(device, requestId, ok ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_FAILURE, 0, null);
            }
            if (!ok || value == null) return;
            final byte[] chunk = Arrays.copyOf(value, value.length);
            h.post(() -> onChunk(serverLink(device), chunk));
        }

        @Override
        public void onDescriptorWriteRequest(final BluetoothDevice device, int requestId,
                                             BluetoothGattDescriptor descriptor, boolean preparedWrite,
                                             boolean responseNeeded, int offset, final byte[] value) {
            BluetoothGattServer s = server;
            if (responseNeeded && s != null) {
                s.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null);
            }
            if (!CCCD_UUID.equals(descriptor.getUuid())) return;
            final boolean enable = Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            h.post(() -> {
                ServerLink link = serverLink(device);
                link.subscribed = enable;
                if (enable) sendAnnounceTo(link);
                statusChanged();
            });
        }

        @Override
        public void onMtuChanged(final BluetoothDevice device, final int mtu) {
            h.post(() -> serverLink(device).mtu = mtu);
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            h.post(() -> {
                serverBusy = false;
                pumpServer();
            });
        }
    };

    // ================================================================== UI notifications

    private void statusChanged() {
        main.post(() -> {
            for (Listener l : listeners) l.onMeshStatusChanged();
        });
    }

    private void conversationChanged(final String id) {
        main.post(() -> {
            for (Listener l : listeners) l.onMeshConversationChanged(id);
        });
    }

    private void error(final String message) {
        main.post(() -> {
            for (Listener l : listeners) l.onMeshError(message);
        });
    }
}
