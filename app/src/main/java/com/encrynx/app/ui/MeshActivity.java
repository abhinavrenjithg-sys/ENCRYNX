package com.encrynx.app.ui;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.data.Models;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.mesh.BleMeshService.MeshPeer;

import java.util.List;

/**
 * Mesh Network screen: start/stop the BLE mesh, see direct links and peers reachable through
 * relays, open the public room or a direct conversation.
 */
public class MeshActivity extends Activity implements BleMeshService.Listener {

    private EncrynxApp app;
    private BleMeshService mesh;

    private View dot;
    private TextView state;
    private TextView detail;
    private TextView problem;
    private Button toggle;
    private LinearLayout peerList;
    private TextView peersEmpty;

    private final BroadcastReceiver adapterReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (s == BluetoothAdapter.STATE_TURNING_OFF || s == BluetoothAdapter.STATE_OFF) {
                mesh.stop();
            }
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = EncrynxApp.get();
        mesh = app.mesh();
        if (mesh == null) {
            Toast.makeText(this, "Mesh keys could not be loaded on this phone.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_mesh);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        dot = findViewById(R.id.mesh_dot);
        state = findViewById(R.id.mesh_state);
        detail = findViewById(R.id.mesh_detail);
        problem = findViewById(R.id.mesh_problem);
        toggle = findViewById(R.id.btn_mesh_toggle);
        peerList = findViewById(R.id.mesh_peers);
        peersEmpty = findViewById(R.id.mesh_peers_empty);

        toggle.setOnClickListener(v -> {
            if (mesh.isRunning()) {
                mesh.stop();
            } else {
                startMesh();
            }
        });
        findViewById(R.id.btn_public_room).setOnClickListener(v -> openChat(Models.BROADCAST_ID));

        mesh.addListener(this);
        if (!mesh.isRunning()) {
            startMesh(); // start automatically when the user opens the mesh screen
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mesh == null) return;
        registerReceiver(adapterReceiver, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mesh != null) unregisterReceiver(adapterReceiver);
    }

    @Override
    protected void onDestroy() {
        if (mesh != null) mesh.removeListener(this);
        super.onDestroy();
    }

    private void startMesh() {
        if (!Ui.hasBluetoothPermissions(this)) {
            Ui.requestBluetoothPermissions(this);
            return;
        }
        BluetoothAdapter a = app.chat().adapter();
        if (a == null) {
            Toast.makeText(this, "This phone does not support Bluetooth.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!a.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), Ui.REQ_ENABLE_BT);
            return;
        }
        mesh.start();
    }

    private void refresh() {
        boolean running = mesh.isRunning();
        int links = mesh.linkCount();
        List<MeshPeer> peers = mesh.reachablePeers();

        if (!running) {
            state.setText("Mesh stopped");
            Ui.setDot(dot, R.color.idle);
        } else if (links == 0) {
            state.setText("Searching for nearby phones…");
            Ui.setDot(dot, R.color.warn);
        } else {
            state.setText("Mesh active");
            Ui.setDot(dot, R.color.ok);
        }
        detail.setText(running
                ? "Direct BLE links: " + links + "  ·  Peers reachable: " + peers.size()
                + "\nAdvertising: " + (mesh.isAdvertising() ? "yes" : "no")
                + "  ·  Scanning: " + (mesh.isScanning() ? "yes" : "no")
                + "\nBattery mode: " + powerLabel(mesh.powerLevel())
                : "Start the mesh to discover and relay for nearby ENCRYNX phones.");
        String issue = running ? mesh.advertiseProblem() : null;
        if (running && Build.VERSION.SDK_INT < Build.VERSION_CODES.S && links == 0) {
            issue = (issue == null ? "" : issue + "\n") + "On Android 11 and older, Location must be turned on for BLE scanning.";
        }
        problem.setVisibility(issue == null ? View.GONE : View.VISIBLE);
        problem.setText(issue);
        toggle.setText(running ? R.string.btn_mesh_stop : R.string.btn_mesh_start);

        peerList.removeAllViews();
        peersEmpty.setVisibility(peers.isEmpty() ? View.VISIBLE : View.GONE);
        long now = System.currentTimeMillis();
        for (MeshPeer p : peers) {
            View row = getLayoutInflater().inflate(R.layout.item_known_device, peerList, false);
            ((TextView) row.findViewById(R.id.known_name)).setText(p.name);
            boolean verified = app.verifications().isVerified(p.deviceId, p.identityKey);
            long ago = Math.max(0, (now - p.lastSeen) / 1000);
            ((TextView) row.findViewById(R.id.known_detail)).setText(p.deviceId
                    + "  ·  " + (p.hops == 1 ? "direct" : p.hops + " hops")
                    + "  ·  seen " + ago + "s ago"
                    + (verified ? "  ·  verified" : "  ·  not verified"));
            row.setOnClickListener(v -> openChat(p.deviceId));
            peerList.addView(row);
        }
    }

    private void openChat(String conversationId) {
        startActivity(new Intent(this, MeshChatActivity.class)
                .putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, conversationId));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == Ui.REQ_ENABLE_BT && resultCode == RESULT_OK) {
            mesh.start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == Ui.REQ_PERMISSIONS) {
            if (Ui.allGranted(grantResults)) {
                startMesh();
            } else {
                Toast.makeText(this, R.string.perm_denied, Toast.LENGTH_LONG).show();
            }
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
    public void onMeshStatusChanged() {
        refresh();
    }

    @Override
    public void onMeshConversationChanged(String conversationId) {
    }

    @Override
    public void onMeshError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        refresh();
    }

    private static String powerLabel(com.encrynx.app.mesh.MeshPowerPolicy.Level level) {
        switch (level) {
            case ACTIVE:
                return "full speed (app open)";
            case BACKGROUND_BUSY:
                return "low power (recent activity)";
            default:
                return "battery saver (idle in background)";
        }
    }
}
