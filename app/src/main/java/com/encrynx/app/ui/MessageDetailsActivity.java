package com.encrynx.app.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.data.Models.State;

/**
 * Message Details: identifier, sender, receiver, timestamp, delivery state and security
 * verification result. Navigation: Chat → select message → Message Details → back to Chat.
 */
public class MessageDetailsActivity extends Activity {

    public static final String EXTRA_MESSAGE_ID = "message_id";

    private LinearLayout container;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_message_details);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        container = findViewById(R.id.details_container);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        container.removeAllViews();
        EncrynxApp app = EncrynxApp.get();
        EncrynxRepository repo = app.repository();
        String id = getIntent().getStringExtra(EXTRA_MESSAGE_ID);
        MessageRecord m = id == null ? null : repo.getMessage(id);
        if (m == null) {
            row("Message", "Not found on this phone.");
            return;
        }

        String peerId = m.isPublicRoom() ? (m.outgoing ? null : m.senderId) : m.outgoing ? m.receiverId : m.senderId;
        PeerDevice peer = peerId == null ? null : repo.getDevice(peerId);
        boolean verified = peer != null && app.verifications().isVerified(peerId, peer.publicKey);

        row("Message ID", m.messageId);
        row("Direction", m.outgoing ? "Sent by this phone" : "Received from peer");
        row("Sender", deviceLabel(repo, m.senderId));
        row("Receiver", deviceLabel(repo, m.receiverId));
        row("Timestamp", Ui.dateTime(m.createdAt) + "\n" + m.createdAt + " (UTC)");
        row("Transport", m.isMesh()
                ? "BLE mesh" + (m.outgoing ? "" : " · " + m.hopCount + (m.hopCount == 1 ? " hop (direct neighbour)" : " hops"))
                : "Direct Bluetooth Classic (RFCOMM)");
        if (!m.isMesh()) {
            row("Session sequence number", m.sequenceNo > 0 ? "#" + m.sequenceNo : "Not assigned (not transmitted)");
        }
        row("Delivery state", Ui.deliveryLabel(m.deliveryState) + deliveryExplanation(m));
        row("Read at", m.readAt == null ? "—" : Ui.dateTime(m.readAt));
        row("Status last updated", Ui.dateTime(m.statusUpdatedAt));
        row("Security verification", securityResult(m));
        if (peerId != null) row("Peer identity", verified
                ? "Verified — fingerprint confirmed by you"
                : "Authenticated by signature, but fingerprint not yet verified by you");
        row("Storage on this phone", m.text != null
                ? "Encrypted at rest (AES-256-GCM, Android Keystore key)"
                : "Encrypted at rest, but could not be decrypted on this phone");
    }

    private static String deviceLabel(EncrynxRepository repo, String deviceId) {
        PeerDevice d = repo.getDevice(deviceId);
        String you = deviceId.equals(repo.localDeviceId()) ? " (this phone)" : "";
        return (d == null ? "Unknown device" : d.deviceName) + you + "\n" + deviceId;
    }

    private static String deliveryExplanation(MessageRecord m) {
        if (!m.outgoing || m.deliveryState == null) {
            return "";
        }
        switch (m.deliveryState) {
            case State.SENT:
                return "\nWritten to the Bluetooth link; waiting for the peer's acknowledgement.";
            case State.DELIVERED:
                return "\nThe peer verified and saved it (authenticated acknowledgement).";
            case State.READ:
                return "\nThe peer displayed it (authenticated read receipt).";
            case State.FAILED:
                return "\nThe link failed before the message was transmitted.";
            default:
                return "";
        }
    }

    private static String securityResult(MessageRecord m) {
        if (m.isMesh()) {
            return meshSecurityResult(m);
        }
        if (m.outgoing) {
            if (State.PENDING.equals(m.deliveryState) || State.FAILED.equals(m.deliveryState)) {
                return "Not transmitted";
            }
            return "Encrypted and authenticated with the session key (AES-256-GCM; keys from signed "
                    + "ECDH P-256 + HKDF-SHA256), sequence #" + m.sequenceNo;
        }
        return "Passed: authentication tag valid, sequence #" + m.sequenceNo
                + " accepted as fresh (not a replay), sender identity signature verified at handshake";
    }

    private static String meshSecurityResult(MessageRecord m) {
        boolean pending = State.PENDING.equals(m.deliveryState) || State.FAILED.equals(m.deliveryState);
        if (m.isPublicRoom()) {
            if (m.outgoing) {
                return pending ? "Not transmitted"
                        : "Public room: signed with this phone's identity key (ECDSA P-256). NOT encrypted — "
                        + "anyone on the mesh can read it.";
            }
            return "Passed: sender signature verified against the announced identity key; packet fresh and not "
                    + "seen before (replay check). Public room — not encrypted.";
        }
        if (m.outgoing) {
            return pending ? "Not transmitted"
                    : "End-to-end encrypted to the recipient's mesh key (ephemeral ECDH P-256 + HKDF-SHA256 + "
                    + "AES-256-GCM) and signed with this phone's identity key. Relaying phones cannot read it.";
        }
        return "Passed: sender signature verified, packet fresh and not seen before (replay check), "
                + "decrypted with this phone's mesh key (authentication tag valid).";
    }

    private void row(String label, String value) {
        View v = getLayoutInflater().inflate(R.layout.item_detail_row, container, false);
        ((TextView) v.findViewById(R.id.detail_label)).setText(label);
        ((TextView) v.findViewById(R.id.detail_value)).setText(value);
        container.addView(v);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
