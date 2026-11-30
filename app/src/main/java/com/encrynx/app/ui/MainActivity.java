package com.encrynx.app.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.bluetooth.BluetoothChatService.ConnectionState;
import com.encrynx.app.data.Models.PeerDevice;

import java.util.List;

/** Home screen. Navigation: Device Discovery; Security &amp; Identity; Chat (when connected). */
@SuppressLint("MissingPermission")
public class MainActivity extends Activity implements BluetoothChatService.Listener {

    private EncrynxApp app;
    private BluetoothChatService chat;

    private View btDot;
    private View connDot;
    private TextView btState;
    private TextView connState;
    private Button btnOpenChat;
    private TextView knownEmpty;
    private LinearLayout knownList;

    private final BroadcastReceiver adapterReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Ui.hasBluetoothPermissions(MainActivity.this)) {
                chat.startListening();
            }
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        app = EncrynxApp.get();
        // Phase 1: Android 13+ asks once before ENCRYNX may show message notifications.
        if (android.os.Build.VERSION.SDK_INT >= 33 && savedInstanceState == null
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
        }
        chat = app.chat();

        ((TextView) findViewById(R.id.local_name)).setText(app.identity().deviceName());
        ((TextView) findViewById(R.id.local_device_id)).setText("Device ID  " + app.identity().deviceId());
        btDot = findViewById(R.id.bt_dot);
        connDot = findViewById(R.id.conn_dot);
        btState = findViewById(R.id.bt_state);
        connState = findViewById(R.id.conn_state);
        btnOpenChat = findViewById(R.id.btn_open_chat);
        knownEmpty = findViewById(R.id.known_empty);
        knownList = findViewById(R.id.known_list);

        findViewById(R.id.btn_discover).setOnClickListener(v ->
                startActivity(new Intent(this, DeviceDiscoveryActivity.class)));
        findViewById(R.id.btn_discoverable).setOnClickListener(v -> makeDiscoverable());
        findViewById(R.id.btn_mesh).setOnClickListener(v ->
                startActivity(new Intent(this, MeshActivity.class)));
        // Always available: finds people nearby over the mesh, no pairing needed.
        btnOpenChat.setOnClickListener(v -> startActivity(new Intent(this, PeopleActivity.class)));
        findViewById(R.id.btn_qr).setOnClickListener(v ->
                startActivity(new Intent(this, QrConnectActivity.class)));
        findViewById(R.id.btn_security).setOnClickListener(v ->
                startActivity(new Intent(this, SecurityActivity.class)));

        chat.addListener(this);
        if (!Ui.hasBluetoothPermissions(this)) {
            Ui.requestBluetoothPermissions(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(adapterReceiver, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        if (Ui.hasBluetoothPermissions(this)) {
            chat.startListening();
        }
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(adapterReceiver);
    }

    @Override
    protected void onDestroy() {
        chat.removeListener(this);
        super.onDestroy();
    }

    private void makeDiscoverable() {
        if (!Ui.hasBluetoothPermissions(this)) {
            Ui.requestBluetoothPermissions(this);
            return;
        }
        if (chat.adapter() == null) {
            Toast.makeText(this, "This phone does not support Bluetooth.", Toast.LENGTH_LONG).show();
            return;
        }
        // Also turns Bluetooth on if needed. The phone stays discoverable for 2 minutes.
        Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120);
        startActivity(i);
        chat.startListening();
    }

    private void refresh() {
        BluetoothAdapter adapter = chat.adapter();
        if (adapter == null) {
            btState.setText("Bluetooth not supported on this phone");
            Ui.setDot(btDot, R.color.error);
        } else if (!Ui.hasBluetoothPermissions(this)) {
            btState.setText("Bluetooth permission needed");
            Ui.setDot(btDot, R.color.warn);
        } else if (adapter.isEnabled()) {
            btState.setText("Bluetooth on");
            Ui.setDot(btDot, R.color.ok);
        } else {
            btState.setText("Bluetooth off");
            Ui.setDot(btDot, R.color.idle);
        }

        ConnectionState s = chat.getState();
        BluetoothChatService.PeerInfo p = chat.getPeer();
        connState.setText(Ui.stateLabel(s, p == null ? "" : p.name));
        Ui.setDot(connDot, Ui.stateColor(s));

        knownList.removeAllViews();
        List<PeerDevice> peers = app.repository().listPeers();
        knownEmpty.setVisibility(peers.isEmpty() ? View.VISIBLE : View.GONE);
        LayoutInflater inflater = getLayoutInflater();
        for (PeerDevice d : peers) {
            View row = inflater.inflate(R.layout.item_known_device, knownList, false);
            ((TextView) row.findViewById(R.id.known_name)).setText(d.deviceName);
            boolean verified = app.verifications().isVerified(d.deviceId, d.publicKey);
            boolean connected = chat.isConnectedTo(d.deviceId);
            String detail = d.deviceId
                    + (verified ? "  ·  verified" : "  ·  not verified")
                    + (connected ? "  ·  connected" : "  ·  last seen " + Ui.dateTime(d.lastSeen));
            ((TextView) row.findViewById(R.id.known_detail)).setText(detail);
            row.setOnClickListener(v -> {
                if (chat.isConnectedTo(d.deviceId)) {
                    openChat(d.deviceId);
                } else {
                    startActivity(new Intent(this, MeshChatActivity.class)
                            .putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, d.deviceId));
                }
            });
            knownList.addView(row);
        }
    }

    private void openChat(String peerId) {
        startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_PEER_ID, peerId));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == Ui.REQ_PERMISSIONS && Ui.allGranted(grantResults)) {
            chat.startListening();
        }
        refresh();
    }

    @Override
    public void onConnectionStateChanged(ConnectionState state) {
        refresh();
    }

    @Override
    public void onConversationChanged(String peerDeviceId) {
        // Home shows no message content.
    }

    @Override
    public void onError(String message) {
        if (hasWindowFocus()) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
    }
}
