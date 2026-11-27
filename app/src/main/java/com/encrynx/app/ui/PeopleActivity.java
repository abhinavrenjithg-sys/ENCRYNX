package com.encrynx.app.ui;

import android.app.Activity;
import android.content.Intent;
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
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.mesh.BleMeshService.MeshPeer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Chat with a person": the easy way to start a conversation. Starts the BLE mesh automatically,
 * lists ENCRYNX phones nearby (no pairing) and opens an end-to-end encrypted chat on one tap.
 */
public class PeopleActivity extends Activity implements BleMeshService.Listener {

    private EncrynxApp app;
    private BleMeshService mesh;

    private View dot;
    private TextView state;
    private View progress;
    private Button action;
    private LinearLayout nearbyList;
    private TextView empty;
    private TextView recentLabel;
    private LinearLayout recentList;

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
        setContentView(R.layout.activity_people);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);

        dot = findViewById(R.id.people_dot);
        state = findViewById(R.id.people_state);
        progress = findViewById(R.id.people_progress);
        action = findViewById(R.id.btn_people_action);
        nearbyList = findViewById(R.id.people_list);
        empty = findViewById(R.id.people_empty);
        recentLabel = findViewById(R.id.people_recent_label);
        recentList = findViewById(R.id.people_recent);

        action.setOnClickListener(v -> Ui.ensureMesh(this, mesh));
        findViewById(R.id.btn_people_public).setOnClickListener(v -> openMeshChat(Models.BROADCAST_ID));
        findViewById(R.id.btn_people_pair).setOnClickListener(v ->
                startActivity(new Intent(this, DeviceDiscoveryActivity.class)));

        mesh.addListener(this);
        Ui.ensureMesh(this, mesh);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mesh != null) refresh();
    }

    @Override
    protected void onDestroy() {
        if (mesh != null) mesh.removeListener(this);
        super.onDestroy();
    }

    private void refresh() {
        boolean running = mesh.isRunning();
        List<MeshPeer> nearby = mesh.reachablePeers();
        BluetoothPeerHolder direct = BluetoothPeerHolder.from(app);

        if (!running) {
            state.setText("Bluetooth search is off");
            Ui.setDot(dot, R.color.idle);
            progress.setVisibility(View.GONE);
            action.setVisibility(View.VISIBLE);
            action.setText("Start searching");
        } else {
            int count = nearby.size() + (direct != null && mesh.reachablePeer(direct.id) == null ? 1 : 0);
            state.setText(count == 0 ? "Searching for people nearby…" : count + " person(s) nearby");
            Ui.setDot(dot, count == 0 ? R.color.warn : R.color.ok);
            progress.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
            action.setVisibility(View.GONE);
        }

        Set<String> shown = new HashSet<>();
        nearbyList.removeAllViews();
        if (direct != null) {
            shown.add(direct.id);
            addRow(nearbyList, direct.name, "Connected by Bluetooth pairing · encrypted",
                    v -> startActivity(new Intent(this, ChatActivity.class)
                            .putExtra(ChatActivity.EXTRA_PEER_ID, direct.id)));
        }
        for (MeshPeer p : nearby) {
            if (!shown.add(p.deviceId)) continue;
            boolean verified = app.verifications().isVerified(p.deviceId, p.identityKey);
            addRow(nearbyList, p.name,
                    (p.hops == 1 ? "Nearby" : p.hops + " hops away") + " · encrypted"
                            + (verified ? " · verified ✓" : ""),
                    v -> openMeshChat(p.deviceId));
        }
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);

        recentList.removeAllViews();
        for (PeerDevice d : app.repository().listPeers()) {
            if (shown.contains(d.deviceId)) continue;
            addRow(recentList, d.deviceName, "Not nearby · tap to read past messages",
                    v -> openMeshChat(d.deviceId));
        }
        recentLabel.setVisibility(recentList.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void addRow(LinearLayout parent, String title, String detail, View.OnClickListener click) {
        View row = getLayoutInflater().inflate(R.layout.item_known_device, parent, false);
        ((TextView) row.findViewById(R.id.known_name)).setText(title);
        ((TextView) row.findViewById(R.id.known_detail)).setText(detail);
        row.setOnClickListener(click);
        parent.addView(row);
    }

    private void openMeshChat(String id) {
        startActivity(new Intent(this, MeshChatActivity.class).putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, id));
    }

    /** The peer of an active direct (paired) connection, if any. */
    private static final class BluetoothPeerHolder {
        final String id;
        final String name;

        BluetoothPeerHolder(String id, String name) {
            this.id = id;
            this.name = name;
        }

        static BluetoothPeerHolder from(EncrynxApp app) {
            com.encrynx.app.bluetooth.BluetoothChatService.PeerInfo p = app.chat().getPeer();
            return p == null ? null : new BluetoothPeerHolder(p.deviceId, p.name);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == Ui.REQ_PERMISSIONS) {
            if (Ui.allGranted(grantResults)) {
                Ui.ensureMesh(this, mesh);
            } else {
                Toast.makeText(this, R.string.perm_denied, Toast.LENGTH_LONG).show();
            }
            refresh();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == Ui.REQ_ENABLE_BT && resultCode == RESULT_OK) {
            Ui.ensureMesh(this, mesh);
        }
        refresh();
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
}
