package com.encrynx.app.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models;
import com.encrynx.app.security.Codec;
import com.encrynx.app.security.IdentityCrypto;
import com.encrynx.app.security.IdentityManager;
import com.encrynx.app.security.MediaVault;
import com.encrynx.app.security.SecureSession;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bluetooth communication layer + message manager for a direct Phone A &lt;-&gt; Phone B link.
 *
 * <p>Transport: Bluetooth Classic RFCOMM (secure socket, so the phones pair). Both phones listen;
 * whichever one taps Connect becomes the client.</p>
 *
 * <p>Protocol v1:</p>
 * <ol>
 *   <li>Both sides send HELLO {id, name, identity key, ephemeral key, signature}. Each verifies that
 *       the device ID matches the identity key and that the signature over the ephemeral key is valid.</li>
 *   <li>Session keys are derived (see {@link SecureSession}). The state becomes SECURE.</li>
 *   <li>Every later frame is a SEC envelope {seq, nonce, ciphertext}; the encrypted inner JSON is a
 *       MSG {id, text, ts} or an ACK {id, state}. Invalid or replayed frames are rejected and
 *       logged; untrusted plaintext is never displayed.</li>
 *   <li>Photos and voice notes (Phase 1): MEDIA_START {id, kind, mime, size, chunks, sha, ts, dur}
 *       followed by MEDIA_CHUNK {id, i, d} frames, each inside its own SEC envelope. The receiver
 *       reassembles, checks the whole-file SHA-256, stores the file encrypted at rest and replies
 *       with the usual DELIVERED ACK. See {@link MediaTransfer}.</li>
 * </ol>
 *
 * Permissions are checked by the screens before calling into this class.
 */
@SuppressLint("MissingPermission")
public final class BluetoothChatService {

    public enum ConnectionState { NONE, LISTENING, CONNECTING, HANDSHAKING, SECURE }

    /** Callbacks are always delivered on the main thread. */
    public interface Listener {
        void onConnectionStateChanged(ConnectionState state);

        /** A message or a message status in the conversation with this peer changed. */
        void onConversationChanged(String peerDeviceId);

        void onError(String message);
    }

    /** The authenticated peer of the current connection. */
    public static final class PeerInfo {
        public final String deviceId;
        public final String name;
        public final byte[] publicKey;
        public final String address;

        PeerInfo(String deviceId, String name, byte[] publicKey, String address) {
            this.deviceId = deviceId;
            this.name = name;
            this.publicKey = publicKey;
            this.address = address;
        }
    }

    private static final class HandshakeException extends Exception {
        HandshakeException(String message) {
            super(message);
        }
    }

    private static final String TAG = "EncrynxBT";
    private static final String SERVICE_NAME = "ENCRYNX";
    /** Service record UUID: identifies ENCRYNX on the RFCOMM channel. */
    public static final UUID SERVICE_UUID = UUID.fromString("7f3c2a10-5b8e-4c1d-9a6f-e3b2c1d0a9f8");
    private static final int PROTOCOL_VERSION = 1;
    public static final int MAX_MESSAGE_CHARS = 2000;

    private final Context context;
    private final IdentityManager identity;
    private final EncrynxRepository repo;
    private final MediaVault media;
    private volatile com.encrynx.app.data.IncomingMessageListener incomingListener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    /** All outgoing SEC frames go through one thread so sequence numbers hit the wire in order. */
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    private AcceptThread acceptThread;
    private ConnectThread connectThread;
    private ConnectedThread connectedThread;
    private volatile ConnectionState state = ConnectionState.NONE;
    private volatile PeerInfo peer;

    public BluetoothChatService(Context context, IdentityManager identity, EncrynxRepository repo, MediaVault media) {
        this.context = context.getApplicationContext();
        this.identity = identity;
        this.repo = repo;
        this.media = media;
    }

    // ------------------------------------------------------------------ public API

    public void setIncomingListener(com.encrynx.app.data.IncomingMessageListener l) {
        incomingListener = l;
    }

    private void notifyIncoming(String peerId, String preview) {
        com.encrynx.app.data.IncomingMessageListener l = incomingListener;
        if (l != null) main.post(() -> l.onIncomingMessage(peerId, peerId, preview, true));
    }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public BluetoothAdapter adapter() {
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        return bm == null ? null : bm.getAdapter();
    }

    public ConnectionState getState() {
        return state;
    }

    /** The authenticated peer, or null if no secure session is active. */
    public PeerInfo getPeer() {
        return state == ConnectionState.SECURE ? peer : null;
    }

    public boolean isConnectedTo(String deviceId) {
        PeerInfo p = getPeer();
        return p != null && p.deviceId.equals(deviceId);
    }

    /** Waits for an incoming connection from the other phone. Safe to call repeatedly. */
    public synchronized void startListening() {
        if (acceptThread != null || connectThread != null || connectedThread != null) {
            return;
        }
        BluetoothAdapter a = adapter();
        if (a == null || !a.isEnabled()) {
            return;
        }
        acceptThread = new AcceptThread(a);
        acceptThread.start();
    }

    public synchronized void connect(BluetoothDevice device) {
        cancelConnectThread();
        cancelConnectedThread();
        cancelAcceptThread();
        peer = null;
        connectThread = new ConnectThread(device);
        setState(ConnectionState.CONNECTING);
        connectThread.start();
    }

    public void disconnect() {
        synchronized (this) {
            cancelConnectThread();
            cancelConnectedThread();
            cancelAcceptThread();
            peer = null;
        }
        setState(ConnectionState.NONE);
        startListening();
    }

    /**
     * Saves the message locally (encrypted, PENDING), then encrypts and transmits it.
     *
     * @return the new message ID, or null if there is no secure session or it could not be saved
     */
    public String sendText(String text) {
        final ConnectedThread t;
        final PeerInfo p;
        synchronized (this) {
            t = connectedThread;
            p = peer;
        }
        if (t == null || p == null || state != ConnectionState.SECURE) {
            postError("Not connected to a verified ENCRYNX device.");
            return null;
        }
        if (text.length() > MAX_MESSAGE_CHARS) {
            postError("Message is too long (max " + MAX_MESSAGE_CHARS + " characters).");
            return null;
        }
        final String id = UUID.randomUUID().toString();
        final String ts = Codec.nowIso();
        if (!repo.storeOutgoing(id, p.deviceId, text, ts)) {
            // Report the failure rather than pretending the message was saved.
            postError("Could not save the message on this phone, so it was not sent.");
            return null;
        }
        writer.execute(() -> {
            try {
                JSONObject inner = new JSONObject()
                        .put("type", "MSG")
                        .put("id", id)
                        .put("text", text)
                        .put("ts", ts);
                SecureSession.Sealed sealed = t.sendSecure(inner);
                repo.markSent(id, sealed.seq, Codec.sha256(sealed.ciphertext));
            } catch (Exception e) {
                Log.w(TAG, "send failed", e);
                repo.markFailed(id);
                postError("Message could not be sent.");
            }
            postConversationChanged(p.deviceId);
        });
        return id;
    }

    /**
     * Sends a photo (JPEG) or voice note (AAC in MP4). The file is saved encrypted on this phone
     * first, then sent in encrypted chunks.
     *
     * @return the new message ID, or null if it could not be sent
     */
    public String sendMedia(final String kind, final String mime, final byte[] data, final long durationMs) {
        final ConnectedThread t;
        final PeerInfo p;
        synchronized (this) {
            t = connectedThread;
            p = peer;
        }
        if (t == null || p == null || state != ConnectionState.SECURE) {
            postError("Not connected to a verified ENCRYNX device.");
            return null;
        }
        if (!MediaTransfer.isValidKind(kind) || !MediaTransfer.allowedMime(kind, mime)) {
            postError("This file type cannot be sent.");
            return null;
        }
        if (data.length == 0 || data.length > MediaTransfer.MAX_FILE_BYTES) {
            postError("File is too large to send (max 1 MB).");
            return null;
        }
        final String id = UUID.randomUUID().toString();
        final String ts = Codec.nowIso();
        try {
            media.save(id, data);
        } catch (Exception e) {
            Log.w(TAG, "media save failed", e);
            postError("Could not save the file on this phone, so it was not sent.");
            return null;
        }
        if (!repo.storeOutgoing(id, p.deviceId, MediaTransfer.label(kind, durationMs), ts,
                com.encrynx.app.data.Models.TRANSPORT_DIRECT, kind, durationMs)) {
            media.delete(id);
            postError("Could not save the message on this phone, so it was not sent.");
            return null;
        }
        writer.execute(() -> {
            try {
                List<byte[]> chunks = MediaTransfer.split(data);
                t.sendSecure(new JSONObject()
                        .put("type", "MEDIA_START")
                        .put("id", id)
                        .put("kind", kind)
                        .put("mime", mime)
                        .put("size", data.length)
                        .put("chunks", chunks.size())
                        .put("sha", Codec.b64(Codec.sha256(data)))
                        .put("ts", ts)
                        .put("dur", durationMs));
                SecureSession.Sealed last = null;
                for (int i = 0; i < chunks.size(); i++) {
                    last = t.sendSecure(new JSONObject()
                            .put("type", "MEDIA_CHUNK")
                            .put("id", id)
                            .put("i", i)
                            .put("d", Codec.b64(chunks.get(i))));
                }
                repo.markSent(id, last == null ? 0 : last.seq, Codec.sha256(data));
            } catch (Exception e) {
                Log.w(TAG, "media send failed", e);
                repo.markFailed(id);
                postError("The file could not be sent.");
            }
            postConversationChanged(p.deviceId);
        });
        return id;
    }

    /** Sends authenticated READ receipts for messages the user has now seen. */
    public void sendReadReceipts(List<String> messageIds) {
        final ConnectedThread t;
        synchronized (this) {
            t = connectedThread;
        }
        if (t == null || state != ConnectionState.SECURE || messageIds.isEmpty()) {
            return;
        }
        for (String id : messageIds) {
            sendAckAsync(t, id, Models.State.READ);
        }
    }

    // ------------------------------------------------------------------ internals

    private void sendAckAsync(final ConnectedThread t, final String messageId, final String ackState) {
        writer.execute(() -> {
            try {
                t.sendSecure(new JSONObject()
                        .put("type", "ACK")
                        .put("id", messageId)
                        .put("state", ackState));
            } catch (Exception e) {
                Log.w(TAG, "ack failed", e);
            }
        });
    }

    private synchronized void onSocketConnected(BluetoothSocket socket) {
        cancelConnectedThread();
        cancelAcceptThread();
        connectedThread = new ConnectedThread(socket);
        setState(ConnectionState.HANDSHAKING);
        connectedThread.start();
    }

    private void connectionEnded(ConnectedThread t, String reason) {
        synchronized (this) {
            if (connectedThread != t) {
                return; // already replaced or deliberately disconnected
            }
            connectedThread = null;
            peer = null;
        }
        if (reason != null) {
            postError(reason);
        }
        setState(ConnectionState.NONE);
        startListening();
    }

    private void cancelAcceptThread() {
        if (acceptThread != null) {
            acceptThread.cancel();
            acceptThread = null;
        }
    }

    private void cancelConnectThread() {
        if (connectThread != null) {
            connectThread.cancel();
            connectThread = null;
        }
    }

    private void cancelConnectedThread() {
        if (connectedThread != null) {
            connectedThread.cancel();
            connectedThread = null;
        }
    }

    private void setState(final ConnectionState s) {
        state = s;
        main.post(() -> {
            for (Listener l : listeners) {
                l.onConnectionStateChanged(s);
            }
        });
    }

    private void postError(final String message) {
        main.post(() -> {
            for (Listener l : listeners) {
                l.onError(message);
            }
        });
    }

    private void postConversationChanged(final String peerId) {
        main.post(() -> {
            for (Listener l : listeners) {
                l.onConversationChanged(peerId);
            }
        });
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ threads

    /** Server side: waits for the other phone to connect. */
    private final class AcceptThread extends Thread {
        private final BluetoothAdapter adapter;
        private volatile BluetoothServerSocket server;
        private volatile boolean cancelled;

        AcceptThread(BluetoothAdapter adapter) {
            super("encrynx-accept");
            this.adapter = adapter;
        }

        @Override
        public void run() {
            try {
                server = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID);
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "listen failed", e);
                synchronized (BluetoothChatService.this) {
                    if (acceptThread == this) {
                        acceptThread = null;
                    }
                }
                return;
            }
            if (cancelled) {
                closeQuietly(server);
                return;
            }
            if (state == ConnectionState.NONE) {
                setState(ConnectionState.LISTENING);
            }
            while (!cancelled) {
                BluetoothSocket socket;
                try {
                    socket = server.accept();
                } catch (IOException e) {
                    break; // closed by cancel() or adapter turned off
                }
                synchronized (BluetoothChatService.this) {
                    if (acceptThread == this && connectThread == null && connectedThread == null) {
                        acceptThread = null;
                        closeQuietly(server);
                        onSocketConnected(socket);
                        return;
                    }
                }
                closeQuietly(socket);
            }
            closeQuietly(server);
            synchronized (BluetoothChatService.this) {
                if (acceptThread == this) {
                    acceptThread = null;
                }
            }
            if (!cancelled && state == ConnectionState.LISTENING) {
                setState(ConnectionState.NONE);
            }
        }

        void cancel() {
            cancelled = true;
            closeQuietly(server);
        }
    }

    /** Client side: connects to the selected phone. */
    private final class ConnectThread extends Thread {
        private final BluetoothDevice device;
        private volatile BluetoothSocket socket;
        private volatile boolean cancelled;

        ConnectThread(BluetoothDevice device) {
            super("encrynx-connect");
            this.device = device;
        }

        @Override
        public void run() {
            try {
                BluetoothAdapter a = adapter();
                if (a != null) {
                    a.cancelDiscovery(); // discovery slows connection setup
                }
                socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID);
                socket.connect();
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "connect failed", e);
                closeQuietly(socket);
                synchronized (BluetoothChatService.this) {
                    if (connectThread != this) {
                        return;
                    }
                    connectThread = null;
                }
                if (!cancelled) {
                    postError("Could not connect. Make sure ENCRYNX is open on the other phone, "
                            + "accept any pairing request, and try again.");
                }
                setState(ConnectionState.NONE);
                startListening();
                return;
            }
            synchronized (BluetoothChatService.this) {
                if (connectThread != this) {
                    closeQuietly(socket);
                    return;
                }
                connectThread = null;
                onSocketConnected(socket);
            }
        }

        void cancel() {
            cancelled = true;
            closeQuietly(socket);
        }
    }

    /** Runs the handshake and then reads frames until the link closes. */
    private final class ConnectedThread extends Thread {
        private final BluetoothSocket socket;
        private final Object writeLock = new Object();
        private DataOutputStream out;
        private SecureSession session;
        private PeerInfo remote;
        /** Photos / voice notes being received on this link (at most a few at a time). */
        private final Map<String, MediaTransfer.Incoming> incomingMedia = new HashMap<>();
        private volatile boolean cancelled;

        ConnectedThread(BluetoothSocket socket) {
            super("encrynx-connected");
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                synchronized (writeLock) {
                    out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                }
                session = new SecureSession();
                handshake(in);

                while (!cancelled) {
                    handleFrame(readJson(in));
                }
            } catch (HandshakeException e) {
                repo.logSecurityEvent(null, "HANDSHAKE", "REJECTED", e.getMessage());
                closeQuietly(socket);
                connectionEnded(this, "Secure handshake failed: " + e.getMessage());
                return;
            } catch (IOException e) {
                Log.i(TAG, "link closed: " + e.getMessage());
            } catch (JSONException | GeneralSecurityException e) {
                Log.w(TAG, "protocol error", e);
                repo.logSecurityEvent(remote == null ? null : remote.deviceId, "PROTOCOL_ERROR", "DISCONNECTED",
                        e.getClass().getSimpleName());
            }
            closeQuietly(socket);
            connectionEnded(this, cancelled ? null : "Connection lost.");
        }

        private void handshake(DataInputStream in) throws IOException, HandshakeException, GeneralSecurityException {
            byte[] eph = session.ephemeralPublicKey();
            JSONObject hello = new JSONObject();
            try {
                hello.put("t", "HELLO")
                        .put("v", PROTOCOL_VERSION)
                        .put("id", identity.deviceId())
                        .put("name", identity.deviceName())
                        .put("ik", Codec.b64(identity.publicKey()))
                        .put("ek", Codec.b64(eph))
                        .put("sig", Codec.b64(identity.sign(IdentityCrypto.helloPayload(identity.deviceId(), eph))));
            } catch (JSONException e) {
                throw new HandshakeException("Could not build handshake");
            }
            writeJson(hello);

            JSONObject peerHello;
            try {
                peerHello = readJson(in);
            } catch (JSONException e) {
                throw new HandshakeException("Malformed handshake");
            }
            PeerInfo p = verifyHello(peerHello, socket.getRemoteDevice().getAddress());
            byte[] peerEph = Codec.unb64(peerHello.optString("ek"));
            try {
                session.establish(identity.deviceId(), p.deviceId, peerEph);
            } catch (GeneralSecurityException e) {
                throw new HandshakeException(e.getMessage());
            }

            remote = p;
            repo.upsertDevice(p.deviceId, p.name, p.publicKey);
            repo.logSecurityEvent(p.deviceId, "HANDSHAKE", "OK",
                    "peer=" + p.deviceId + " signature verified, session keys derived");
            synchronized (BluetoothChatService.this) {
                if (connectedThread != this) {
                    throw new IOException("Superseded");
                }
                peer = p;
            }
            setState(ConnectionState.SECURE);
        }

        private PeerInfo verifyHello(JSONObject h, String address) throws HandshakeException {
            try {
                if (!"HELLO".equals(h.optString("t")) || h.optInt("v") != PROTOCOL_VERSION) {
                    throw new HandshakeException("Unsupported protocol version");
                }
                String id = h.getString("id");
                String name = h.optString("name", "Unknown device").trim();
                if (name.isEmpty()) {
                    name = "Unknown device";
                }
                if (name.length() > 64) {
                    name = name.substring(0, 64);
                }
                byte[] ik = Codec.unb64(h.getString("ik"));
                byte[] ek = Codec.unb64(h.getString("ek"));
                byte[] sig = Codec.unb64(h.getString("sig"));
                if (!IdentityCrypto.deviceIdFor(ik).equals(id)) {
                    throw new HandshakeException("Device ID does not match its identity key");
                }
                if (id.equals(identity.deviceId())) {
                    throw new HandshakeException("Peer presented this phone's own identity");
                }
                if (!IdentityCrypto.verify(ik, IdentityCrypto.helloPayload(id, ek), sig)) {
                    throw new HandshakeException("Identity signature is invalid");
                }
                return new PeerInfo(id, name, ik, address);
            } catch (JSONException | IllegalArgumentException e) {
                throw new HandshakeException("Malformed handshake");
            }
        }

        private void handleFrame(JSONObject env) throws JSONException {
            String peerId = remote.deviceId;
            if (!"SEC".equals(env.optString("t"))) {
                repo.logSecurityEvent(peerId, "UNEXPECTED_FRAME", "REJECTED", "type=" + env.optString("t"));
                return;
            }
            long seq = env.optLong("seq", -1);
            byte[] nonce;
            byte[] ct;
            try {
                nonce = Codec.unb64(env.getString("n"));
                ct = Codec.unb64(env.getString("c"));
            } catch (IllegalArgumentException e) {
                repo.logSecurityEvent(peerId, "MALFORMED_FRAME", "REJECTED", "seq=" + seq);
                return;
            }

            byte[] plaintext;
            try {
                plaintext = session.open(seq, nonce, ct);
            } catch (SecureSession.ReplayException e) {
                repo.logSecurityEvent(peerId, "REPLAY_CHECK", "REJECTED", e.getMessage());
                postError("A replayed message was rejected.");
                return;
            } catch (GeneralSecurityException e) {
                repo.logSecurityEvent(peerId, "INTEGRITY_CHECK", "REJECTED",
                        "seq=" + seq + " authentication tag invalid");
                postError("A message failed its integrity check and was rejected.");
                return;
            }

            JSONObject inner = new JSONObject(Codec.fromUtf8(plaintext));
            String type = inner.optString("type");
            if ("MSG".equals(type)) {
                String id = inner.getString("id");
                String text = inner.getString("text");
                String ts = inner.optString("ts");
                if (Codec.parseIso(ts) == null) {
                    ts = Codec.nowIso();
                }
                if (text.length() > MAX_MESSAGE_CHARS) {
                    text = text.substring(0, MAX_MESSAGE_CHARS);
                }
                if (repo.messageExists(id)) {
                    repo.logSecurityEvent(peerId, "DUPLICATE_MESSAGE", "REJECTED", "id=" + id);
                    return;
                }
                if (repo.storeIncoming(id, peerId, text, ts, seq, Codec.sha256(ct))) {
                    // DELIVERED means "verified and saved by the recipient", not merely "bytes written".
                    sendAckAsync(this, id, Models.State.DELIVERED);
                    postConversationChanged(peerId);
                    notifyIncoming(peerId, text);
                } else {
                    postError("A message arrived but could not be saved on this phone.");
                }
            } else if ("ACK".equals(type)) {
                if (repo.applyAck(inner.getString("id"), peerId, inner.getString("state"))) {
                    postConversationChanged(peerId);
                }
            } else if ("MEDIA_START".equals(type)) {
                handleMediaStart(peerId, inner);
            } else if ("MEDIA_CHUNK".equals(type)) {
                handleMediaChunk(peerId, inner, seq, ct);
            } else {
                repo.logSecurityEvent(peerId, "UNKNOWN_MESSAGE_TYPE", "IGNORED", "type=" + type);
            }
        }

        private void handleMediaStart(String peerId, JSONObject m) throws JSONException {
            String id = m.getString("id");
            if (repo.messageExists(id) || incomingMedia.containsKey(id)) {
                repo.logSecurityEvent(peerId, "DUPLICATE_MESSAGE", "REJECTED", "id=" + id);
                return;
            }
            if (incomingMedia.size() >= 3) {
                repo.logSecurityEvent(peerId, "MEDIA_TRANSFER", "REJECTED", "too many transfers at once");
                return;
            }
            String ts = m.optString("ts");
            if (Codec.parseIso(ts) == null) {
                ts = Codec.nowIso();
            }
            try {
                incomingMedia.put(id, new MediaTransfer.Incoming(id, m.getString("kind"), m.getString("mime"),
                        m.getInt("size"), m.getInt("chunks"), Codec.unb64(m.getString("sha")),
                        m.optLong("dur", 0), ts));
            } catch (IllegalArgumentException e) {
                repo.logSecurityEvent(peerId, "MEDIA_TRANSFER", "REJECTED", e.getMessage());
            }
        }

        private void handleMediaChunk(String peerId, JSONObject m, long seq, byte[] ct) throws JSONException {
            String id = m.getString("id");
            MediaTransfer.Incoming in = incomingMedia.get(id);
            if (in == null) {
                return; // transfer was rejected at MEDIA_START
            }
            boolean done;
            try {
                done = in.accept(m.getInt("i"), Codec.unb64(m.getString("d")));
            } catch (IllegalArgumentException e) {
                incomingMedia.remove(id);
                repo.logSecurityEvent(peerId, "MEDIA_TRANSFER", "REJECTED", e.getMessage());
                return;
            }
            if (!done) {
                return;
            }
            incomingMedia.remove(id);
            byte[] file;
            try {
                file = in.assemble();
            } catch (IllegalStateException e) {
                repo.logSecurityEvent(peerId, "INTEGRITY_CHECK", "REJECTED", "media " + id + ": " + e.getMessage());
                postError("A file failed its integrity check and was rejected.");
                return;
            }
            try {
                media.save(id, file);
            } catch (Exception e) {
                Log.w(TAG, "media save failed", e);
                postError("A file arrived but could not be saved on this phone.");
                return;
            }
            if (repo.storeIncoming(id, peerId, identity.deviceId(), MediaTransfer.label(in.kind, in.durationMs),
                    in.createdAt, seq, Codec.sha256(file), com.encrynx.app.data.Models.TRANSPORT_DIRECT, null,
                    in.kind, in.durationMs)) {
                sendAckAsync(this, id, Models.State.DELIVERED);
                postConversationChanged(peerId);
                notifyIncoming(peerId, MediaTransfer.label(in.kind, in.durationMs));
            } else {
                media.delete(id);
                postError("A file arrived but could not be saved on this phone.");
            }
        }

        SecureSession.Sealed sendSecure(JSONObject inner) throws IOException, GeneralSecurityException {
            SecureSession.Sealed sealed = session.seal(Codec.utf8(inner.toString()));
            JSONObject env = new JSONObject();
            try {
                env.put("t", "SEC")
                        .put("seq", sealed.seq)
                        .put("n", Codec.b64(sealed.nonce))
                        .put("c", Codec.b64(sealed.ciphertext));
            } catch (JSONException e) {
                throw new IOException(e);
            }
            writeJson(env);
            return sealed;
        }

        private void writeJson(JSONObject o) throws IOException {
            synchronized (writeLock) {
                if (out == null) {
                    throw new IOException("Not connected");
                }
                FrameIO.write(out, Codec.utf8(o.toString()));
            }
        }

        private JSONObject readJson(DataInputStream in) throws IOException, JSONException {
            return new JSONObject(Codec.fromUtf8(FrameIO.read(in)));
        }

        void cancel() {
            cancelled = true;
            closeQuietly(socket);
        }
    }
}
