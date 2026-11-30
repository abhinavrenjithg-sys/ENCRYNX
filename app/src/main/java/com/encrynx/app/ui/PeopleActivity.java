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
import com.encrynx.app.data.Models.ChatGroup;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.mesh.MeshGroups;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.mesh.BleMeshService.MeshPeer;

import java.util.ArrayList;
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
        findViewById(R.id.btn_people_group).setOnClickListener(v -> newGroup());
        findViewById(R.id.btn_room_create).setOnClickListener(v -> createRoom());
        findViewById(R.id.btn_room_join).setOnClickListener(v -> joinRoom());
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
        for (String code : app.rooms().joined()) {
            addRow(recentList, "Room " + code, "Code room · anyone with code " + code + " can join",
                    v -> openMeshChat(com.encrynx.app.mesh.MeshRooms.conversationId(code)));
        }
        for (ChatGroup g : app.repository().listGroups()) {
            int reachable = 0;
            for (String m : g.members) {
                if (mesh.reachablePeer(m) != null) reachable++;
            }
            addRow(recentList, "# " + g.name, "Group · " + g.members.size() + " members · "
                    + reachable + " reachable now · encrypted", v -> openMeshChat(g.groupId));
        }
        for (PeerDevice d : app.repository().listPeers()) {
            if (shown.contains(d.deviceId)) continue;
            addRow(recentList, d.deviceName, "Not nearby · tap to read past messages",
                    v -> openMeshChat(d.deviceId));
        }
        recentLabel.setVisibility(recentList.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ code rooms (Phase 1)

    private void createRoom() {
        final String code = com.encrynx.app.mesh.MeshRooms.newCode();
        app.rooms().join(code);
        Ui.ensureMesh(this, mesh);
        TextView big = new TextView(this);
        big.setText(code);
        big.setTextSize(48);
        big.setLetterSpacing(0.3f);
        big.setGravity(android.view.Gravity.CENTER);
        big.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        big.setPadding(pad, pad, pad, pad);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Room created")
                .setMessage("Tell people nearby to tap Join room and enter this code:")
                .setView(big)
                .setNeutralButton("Share code", (d, w) -> startActivity(Intent.createChooser(
                        new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                                "Join my ENCRYNX room: open ENCRYNX → Chat with a person → Join room → " + code),
                        "Share room code")))
                .setPositiveButton("Open room", (d, w) ->
                        openMeshChat(com.encrynx.app.mesh.MeshRooms.conversationId(code)))
                .show();
        refresh();
    }

    private void joinRoom() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setHint("4-digit code");
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        in.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        in.setTextSize(28);
        in.setGravity(android.view.Gravity.CENTER);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(in, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.btn_room_join)
                .setMessage("Enter the 4-digit code of the room.")
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("Join", (d, w) -> {
                    String code = in.getText().toString().trim();
                    if (!com.encrynx.app.mesh.MeshRooms.isValidCode(code)) {
                        Toast.makeText(this, "Enter exactly 4 digits.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    app.rooms().join(code);
                    Ui.ensureMesh(this, mesh);
                    openMeshChat(com.encrynx.app.mesh.MeshRooms.conversationId(code));
                })
                .show();
    }

    /** Creates a group from the people who are reachable on the mesh right now. */
    private void newGroup() {
        final List<MeshPeer> nearby = new ArrayList<>();
        for (MeshPeer p : mesh.reachablePeers()) {
            if (p.meshKey != null) nearby.add(p);
        }
        if (nearby.isEmpty()) {
            Toast.makeText(this, "No one is nearby yet. Open ENCRYNX on the other phones first.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[nearby.size()];
        final boolean[] checked = new boolean[nearby.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = nearby.get(i).name + (nearby.get(i).hops == 1 ? "" : "  (" + nearby.get(i).hops + " hops)");
        }
        final android.widget.EditText nameInput = new android.widget.EditText(this);
        nameInput.setHint("Group name");
        nameInput.setSingleLine(true);
        nameInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MeshGroups.MAX_NAME_CHARS)});
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView hint = new TextView(this);
        hint.setText(R.string.group_hint);
        box.addView(nameInput);
        box.addView(hint);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.btn_new_group)
                .setView(box)
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("Create", (d, w) -> {
                    List<String> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) chosen.add(nearby.get(i).deviceId);
                    }
                    try {
                        List<String> members = MeshGroups.members(app.identity().deviceId(), chosen);
                        ChatGroup g = new ChatGroup(MeshGroups.newGroupId(),
                                MeshGroups.cleanName(nameInput.getText().toString()), members, app.identity().deviceId());
                        if (!app.repository().saveGroup(g)) {
                            Toast.makeText(this, "Could not create the group.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        app.repository().logSecurityEvent(null, "MESH_GROUP", "CREATED",
                                "group " + g.groupId + " with " + members.size() + " members");
                        openMeshChat(g.groupId);
                    } catch (IllegalArgumentException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .show();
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
        if (Models.isGroupId(conversationId)) refresh(); // a new group may have arrived
    }

    @Override
    public void onMeshError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        refresh();
    }
}
