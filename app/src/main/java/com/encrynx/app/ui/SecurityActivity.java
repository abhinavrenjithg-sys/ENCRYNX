package com.encrynx.app.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models.LedgerReport;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.data.Models.SecurityEvent;
import com.encrynx.app.security.IdentityCrypto;
import com.encrynx.app.security.IdentityManager;
import com.encrynx.app.security.PeerVerificationStore;

import java.util.List;

/**
 * Security &amp; Device Identity: local device ID, public-key fingerprint and peer verification
 * state, plus ledger verification and recent security events. Private keys are never displayed.
 * Navigation: Home/Chat → Security &amp; Identity → Back.
 */
public class SecurityActivity extends Activity implements BluetoothChatService.Listener {

    public static final String EXTRA_PEER_ID = "peer_id";

    private EncrynxApp app;
    private EncrynxRepository repo;
    private PeerVerificationStore verifications;
    private String peerId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_security);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        app = EncrynxApp.get();
        repo = app.repository();
        verifications = app.verifications();

        IdentityManager id = app.identity();
        ((TextView) findViewById(R.id.sec_local_name)).setText(id.deviceName());
        ((TextView) findViewById(R.id.sec_local_id)).setText("Device ID  " + id.deviceId());
        ((TextView) findViewById(R.id.sec_local_fp)).setText(id.fingerprint());

        findViewById(R.id.btn_verify_ledger).setOnClickListener(v -> verifyLedger());
        app.chat().addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        peerId = getIntent().getStringExtra(EXTRA_PEER_ID);
        if (peerId == null && app.chat().getPeer() != null) {
            peerId = app.chat().getPeer().deviceId;
        }
        renderPeer();
        renderEvents();
    }

    @Override
    protected void onDestroy() {
        app.chat().removeListener(this);
        super.onDestroy();
    }

    private void renderPeer() {
        PeerDevice peer = peerId == null ? null : repo.getDevice(peerId);
        View section = findViewById(R.id.sec_peer_section);
        View none = findViewById(R.id.sec_no_peer);
        if (peer == null || peer.publicKey == null) {
            section.setVisibility(View.GONE);
            none.setVisibility(View.VISIBLE);
            return;
        }
        section.setVisibility(View.VISIBLE);
        none.setVisibility(View.GONE);

        boolean connected = app.chat().isConnectedTo(peer.deviceId);
        ((TextView) findViewById(R.id.sec_peer_name)).setText(
                peer.deviceName + (connected ? "  ·  connected" : "  ·  not connected"));
        ((TextView) findViewById(R.id.sec_peer_id)).setText("Device ID  " + peer.deviceId);
        ((TextView) findViewById(R.id.sec_peer_fp)).setText(IdentityCrypto.fingerprint(peer.publicKey));

        boolean verified = verifications.isVerified(peer.deviceId, peer.publicKey);
        TextView state = findViewById(R.id.sec_verify_state);
        state.setText(verified ? "Verified by you" : "Not verified — compare fingerprints on both phones");
        Ui.setDot(findViewById(R.id.sec_verify_dot), verified ? R.color.ok : R.color.warn);

        Button toggle = findViewById(R.id.btn_verify_toggle);
        toggle.setText(verified ? R.string.btn_unmark_verified : R.string.btn_mark_verified);
        toggle.setOnClickListener(v -> {
            verifications.setVerified(peer.deviceId, peer.publicKey, !verified);
            repo.logSecurityEvent(peer.deviceId, "PEER_VERIFICATION", verified ? "REMOVED" : "VERIFIED",
                    "user compared fingerprints");
            renderPeer();
            renderEvents();
        });
    }

    private void verifyLedger() {
        LedgerReport r = repo.verifyLedger();
        TextView out = findViewById(R.id.ledger_result);
        out.setVisibility(View.VISIBLE);
        if (r.intact) {
            out.setTextColor(getColor(R.color.ok));
            out.setText("Intact · " + r.entries + " hash-linked entries verified.");
        } else {
            out.setTextColor(getColor(R.color.error));
            out.setText("Tampering detected · " + r.problem);
        }
    }

    private void renderEvents() {
        LinearLayout list = findViewById(R.id.events_list);
        list.removeAllViews();
        List<SecurityEvent> events = repo.recentSecurityEvents(25);
        findViewById(R.id.events_empty).setVisibility(events.isEmpty() ? View.VISIBLE : View.GONE);
        for (SecurityEvent e : events) {
            View row = getLayoutInflater().inflate(R.layout.item_event, list, false);
            TextView title = row.findViewById(R.id.event_title);
            title.setText(e.eventType + "  —  " + e.result);
            boolean bad = "REJECTED".equals(e.result) || "DISCONNECTED".equals(e.result);
            title.setTextColor(getColor(bad ? R.color.error : R.color.text_primary));
            ((TextView) row.findViewById(R.id.event_detail)).setText(
                    Ui.dateTime(e.eventTime) + (e.metadata == null ? "" : "\n" + e.metadata));
            list.addView(row);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onConnectionStateChanged(BluetoothChatService.ConnectionState state) {
        if (peerId == null && app.chat().getPeer() != null) {
            peerId = app.chat().getPeer().deviceId;
        }
        renderPeer();
        renderEvents();
    }

    @Override
    public void onConversationChanged(String peerDeviceId) {
    }

    @Override
    public void onError(String message) {
        renderEvents();
    }
}
