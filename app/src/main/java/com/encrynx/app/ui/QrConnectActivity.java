package com.encrynx.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.security.IdentityCrypto;
import com.encrynx.app.security.IdentityManager;
import com.encrynx.app.security.InviteLink;
import com.encrynx.app.security.QrIdentity;
import com.encrynx.app.security.RoomLink;
import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import com.journeyapps.barcodescanner.CaptureActivity;

/**
 * Connect with QR code: shows this phone's identity as a QR code and scans the other phone's.
 * A successful scan saves the peer as verified (in-person key check), starts the mesh and opens
 * an end-to-end encrypted chat. No Bluetooth pairing is needed.
 */
public class QrConnectActivity extends Activity {

    public static final String EXTRA_START_SCAN = "start_scan";

    private static final int REQ_SCAN = 61;
    private static final int REQ_CAMERA = 62;

    private EncrynxApp app;
    private BleMeshService mesh;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = EncrynxApp.get();
        mesh = app.mesh();
        if (mesh == null) {
            Toast.makeText(this, "Keys could not be loaded on this phone.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_qr);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        status = findViewById(R.id.qr_status);

        IdentityManager id = app.identity();
        ((TextView) findViewById(R.id.qr_name)).setText(id.deviceName() + "\n" + id.deviceId());
        ((TextView) findViewById(R.id.qr_fp)).setText(id.fingerprint());
        try {
            String payload = new QrIdentity(id.deviceId(), id.deviceName(), id.publicKey(), mesh.meshPublicKey()).encode();
            Bitmap bmp = new BarcodeEncoder().encodeBitmap(payload, BarcodeFormat.QR_CODE, 720, 720);
            ((ImageView) findViewById(R.id.qr_image)).setImageBitmap(bmp);
        } catch (Exception e) {
            status.setText("Could not create the QR code on this phone.");
        }

        findViewById(R.id.btn_scan).setOnClickListener(v -> startScan());
        findViewById(R.id.btn_share_link).setOnClickListener(v -> shareLink());
        findViewById(R.id.btn_paste_link).setOnClickListener(v -> pasteLink());

        // Start the mesh now, so the other phone can reach this one as soon as it scans.
        Ui.ensureMesh(this, mesh);
        handleLinkIntent(getIntent());
        if (savedInstanceState == null && getIntent().getBooleanExtra(EXTRA_START_SCAN, false)) {
            startScan();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleLinkIntent(intent);
    }

    // ------------------------------------------------------------------ invite links (Phase 1)

    private String myCard() {
        IdentityManager id = app.identity();
        return new QrIdentity(id.deviceId(), id.deviceName(), id.publicKey(), mesh.meshPublicKey()).encode();
    }

    private void shareLink() {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Chat with me on ENCRYNX")
                .putExtra(Intent.EXTRA_TEXT, InviteLink.shareText(app.identity().deviceName(), myCard()));
        startActivity(Intent.createChooser(send, "Share invite link"));
    }

    private void pasteLink() {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        CharSequence text = null;
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            text = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        }
        if (text == null || text.length() == 0) {
            Toast.makeText(this, "Copy the invite link first, then tap Paste invite link.", Toast.LENGTH_LONG).show();
            return;
        }
        onInviteText(text.toString());
    }

    /** Opened from a tapped encrynx:// or https://encrynx.netlify.app/join link. */
    private void handleLinkIntent(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            onInviteText(intent.getDataString());
        }
    }

    private void onInviteText(String text) {
        String room = RoomLink.extract(text);
        if (room != null && text != null && text.contains("room")) {
            RoomDialogs.joinAndOpen(this, room);
            finish();
            return;
        }
        try {
            addPeer(InviteLink.extract(text), false);
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startScan() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        // Launch the ZXing scanner screen directly (its standard "SCAN" intent extras).
        Intent i = new Intent(this, CaptureActivity.class)
                .setAction("com.google.zxing.client.android.SCAN")
                .putExtra("SCAN_FORMATS", "QR_CODE")
                .putExtra("PROMPT_MESSAGE", "Scan the QR code on the other phone's ENCRYNX screen")
                .putExtra("BEEP_ENABLED", false)
                .putExtra("SCAN_ORIENTATION_LOCKED", false);
        startActivityForResult(i, REQ_SCAN);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == Ui.REQ_ENABLE_BT) {
            if (resultCode == RESULT_OK) Ui.ensureMesh(this, mesh);
            return;
        }
        if (requestCode != REQ_SCAN) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        String contents = resultCode == RESULT_OK && data != null ? data.getStringExtra("SCAN_RESULT") : null;
        if (contents == null) {
            status.setText("Scan cancelled.");
            return;
        }
        onScanned(contents);
    }

    private void onScanned(String text) {
        String room = RoomLink.extract(text);
        if (room != null) {
            RoomDialogs.joinAndOpen(this, room);
            finish();
            return;
        }
        // A QR can hold the identity card itself, or an invite link (the Windows app shows either).
        String card = text;
        try {
            card = InviteLink.extract(text);
        } catch (IllegalArgumentException notALink) {
            // plain card
        }
        addPeer(card, true);
    }

    /**
     * Adds the peer from a QR code (scanned in person, so marked verified) or an invite link
     * (received remotely, so NOT marked verified until fingerprints are compared).
     */
    private void addPeer(String text, boolean inPerson) {
        QrIdentity peer;
        try {
            peer = QrIdentity.parse(text);
        } catch (IllegalArgumentException e) {
            app.repository().logSecurityEvent(null, "QR_CONNECT", "REJECTED", e.getMessage());
            status.setText(e.getMessage());
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        if (peer.deviceId.equals(app.identity().deviceId())) {
            status.setText("That is this phone's own QR code. Scan the other phone.");
            return;
        }
        app.repository().upsertDevice(peer.deviceId, peer.name, peer.identityKey);
        String fp = IdentityCrypto.fingerprint(peer.identityKey).replace('\n', ' ');
        if (inPerson) {
            app.verifications().setVerified(peer.deviceId, peer.identityKey, true);
            app.repository().logSecurityEvent(peer.deviceId, "QR_CONNECT", "VERIFIED",
                    "identity key scanned in person, fingerprint " + fp);
        } else {
            app.repository().logSecurityEvent(peer.deviceId, "INVITE_LINK", "ADDED",
                    "identity key received in an invite link (not verified in person), fingerprint " + fp);
        }
        mesh.addKnownPeer(peer.deviceId, peer.name, peer.identityKey, peer.meshKey);
        Ui.ensureMesh(this, mesh);

        Toast.makeText(this, inPerson ? "Connected to " + peer.name + " — identity verified"
                : "Added " + peer.name + ". Chat opens when their phone is nearby. Compare fingerprints to verify.",
                Toast.LENGTH_LONG).show();
        startActivity(new Intent(this, MeshChatActivity.class)
                .putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, peer.deviceId));
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_CAMERA) {
            if (Ui.allGranted(grantResults)) {
                startScan();
            } else {
                status.setText("Camera permission is needed to scan a QR code.");
            }
            return;
        }
        if (requestCode == Ui.REQ_PERMISSIONS && Ui.allGranted(grantResults)) {
            Ui.ensureMesh(this, mesh);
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
}
