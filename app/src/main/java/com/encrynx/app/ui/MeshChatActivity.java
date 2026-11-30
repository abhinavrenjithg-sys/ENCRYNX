package com.encrynx.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.mesh.BleMeshService.MeshPeer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mesh conversation: the public room ({@link Models#BROADCAST_ID}), an end-to-end encrypted
 * direct conversation with one peer, or (Phase 1) an end-to-end encrypted group chat, all
 * delivered over the BLE mesh.
 */
public class MeshChatActivity extends Activity implements BleMeshService.Listener {

    public static final String EXTRA_CONVERSATION_ID = "conversation_id";

    private EncrynxApp app;
    private BleMeshService mesh;
    private EncrynxRepository repo;
    private String conversationId;
    private boolean publicRoom;
    private Models.ChatGroup group;
    /** 4-digit code when this is a code room, else null. */
    private String roomCode;

    private View dot;
    private TextView title;
    private TextView subtitle;
    private TextView banner;
    private ListView list;
    private EditText input;
    private Button btnSend;

    private final List<MessageRecord> messages = new ArrayList<>();
    private final Map<String, String> names = new HashMap<>();
    private MessagesAdapter adapter;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = EncrynxApp.get();
        mesh = app.mesh();
        repo = app.repository();
        conversationId = getIntent().getStringExtra(EXTRA_CONVERSATION_ID);
        if (mesh == null || conversationId == null) {
            finish();
            return;
        }
        publicRoom = Models.BROADCAST_ID.equals(conversationId);
        if (Models.isRoomId(conversationId)) {
            roomCode = com.encrynx.app.mesh.MeshRooms.codeOf(conversationId);
        }
        if (Models.isGroupId(conversationId)) {
            group = repo.getGroup(conversationId);
            if (group == null) {
                finish();
                return;
            }
        }

        setContentView(R.layout.activity_chat);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        dot = findViewById(R.id.chat_dot);
        title = findViewById(R.id.chat_peer_name);
        subtitle = findViewById(R.id.chat_peer_state);
        banner = findViewById(R.id.chat_banner);
        list = findViewById(R.id.message_list);
        input = findViewById(R.id.message_input);
        btnSend = findViewById(R.id.btn_send);
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(BleMeshService.MAX_TEXT_CHARS)});

        adapter = new MessagesAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) ->
                startActivity(new Intent(this, MessageDetailsActivity.class)
                        .putExtra(MessageDetailsActivity.EXTRA_MESSAGE_ID, messages.get(position).messageId)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            ChatTools.messageMenu(this, repo, messages.get(position), this::reload);
            return true;
        });
        btnSend.setOnClickListener(v -> send());
        mesh.addListener(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        ChatTools.onExportResult(this, requestCode, resultCode, data, repo, conversationId, String.valueOf(getTitle()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        app.notifier().setVisibleConversation(conversationId);
        updateHeader();
        reload();
        markVisibleAsRead();
    }

    @Override
    protected void onPause() {
        resumed = false;
        app.notifier().setVisibleConversation(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (mesh != null) mesh.removeListener(this);
        super.onDestroy();
    }

    private boolean canSend() {
        if (!mesh.isRunning()) return false;
        if (publicRoom || roomCode != null) return true;
        if (group != null) return reachableMembers() > 0;
        MeshPeer p = mesh.reachablePeer(conversationId);
        return p != null && p.meshKey != null;
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (!canSend()) {
            Toast.makeText(this, publicRoom ? "Start the mesh first."
                            : group != null ? "No group members are reachable right now."
                            : "This peer is not reachable right now.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (publicRoom) {
            mesh.sendPublic(text);
        } else if (roomCode != null) {
            if (!app.rooms().isJoined(roomCode)) {
                Toast.makeText(this, "You left this room. Join it again to send.", Toast.LENGTH_SHORT).show();
                return;
            }
            mesh.sendRoom(roomCode, text);
        } else if (group != null) {
            mesh.sendGroup(group.groupId, text);
        } else {
            mesh.sendDirect(conversationId, text);
        }
        input.setText("");
    }

    private void updateHeader() {
        boolean sendable = canSend();
        input.setEnabled(sendable);
        btnSend.setEnabled(sendable);
        if (publicRoom) {
            title.setText("# public room");
            setTitle("Mesh public room");
            int peers = mesh.reachablePeers().size();
            subtitle.setText(mesh.isRunning()
                    ? peers + " peer(s) on the mesh  ·  " + mesh.linkCount() + " direct link(s)"
                    : "Mesh stopped");
            Ui.setDot(dot, mesh.isRunning() && mesh.linkCount() > 0 ? R.color.ok
                    : mesh.isRunning() ? R.color.warn : R.color.idle);
            banner.setText(R.string.mesh_public_warning);
            banner.setVisibility(View.VISIBLE);
            return;
        }
        if (roomCode != null) {
            title.setText("Room " + roomCode);
            setTitle("Room " + roomCode);
            int peers = mesh.reachablePeers().size();
            subtitle.setText(mesh.isRunning()
                    ? "Code " + roomCode + "  ·  " + peers + " phone(s) on the mesh"
                    : "Mesh stopped");
            Ui.setDot(dot, mesh.isRunning() && mesh.linkCount() > 0 ? R.color.ok
                    : mesh.isRunning() ? R.color.warn : R.color.idle);
            banner.setText(R.string.room_warning);
            banner.setVisibility(View.VISIBLE);
            return;
        }
        if (group != null) {
            int reachable = reachableMembers();
            title.setText("# " + group.name);
            setTitle(group.name);
            subtitle.setText(group.members.size() + " members · " + reachable + " reachable now · end-to-end encrypted");
            Ui.setDot(dot, reachable > 0 ? R.color.ok : R.color.idle);
            if (reachable == 0) {
                banner.setText("No members reachable — showing saved history. Messages can be sent when a member is on the mesh.");
                banner.setVisibility(View.VISIBLE);
            } else {
                banner.setVisibility(View.GONE);
            }
            return;
        }
        PeerDevice device = repo.getDevice(conversationId);
        MeshPeer peer = mesh.reachablePeer(conversationId);
        String name = peer != null ? peer.name : device != null ? device.deviceName : "Unknown device";
        title.setText(name);
        setTitle(name);
        if (peer != null) {
            subtitle.setText("Reachable via mesh · " + (peer.hops == 1 ? "direct" : peer.hops + " hops")
                    + " · end-to-end encrypted");
            Ui.setDot(dot, R.color.ok);
        } else {
            subtitle.setText(mesh.isRunning() ? "Not reachable right now" : "Mesh stopped");
            Ui.setDot(dot, R.color.idle);
        }
        boolean verified = device != null && app.verifications().isVerified(conversationId, device.publicKey);
        if (peer == null) {
            banner.setText("Not reachable — showing saved history. Messages can be sent when this peer is on the mesh.");
            banner.setVisibility(View.VISIBLE);
        } else if (!verified) {
            banner.setText("Identity not verified yet. Compare fingerprints in Security & identity (⋮ menu).");
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
    }

    private void reload() {
        messages.clear();
        messages.addAll(repo.getConversation(conversationId));
        adapter.notifyDataSetChanged();
        if (!messages.isEmpty()) list.setSelection(messages.size() - 1);
    }

    private void markVisibleAsRead() {
        if (!resumed) return;
        List<String> ids = repo.markIncomingRead(conversationId);
        if (!ids.isEmpty()) {
            mesh.sendReadReceipts(conversationId, ids);
            reload();
        }
    }

    private int reachableMembers() {
        if (group == null || !mesh.isRunning()) return 0;
        int n = 0;
        String me = app.identity().deviceId();
        for (String m : group.members) {
            if (m.equals(me)) continue;
            MeshPeer p = mesh.reachablePeer(m);
            if (p != null && p.meshKey != null) n++;
        }
        return n;
    }

    private void showMembers() {
        String me = app.identity().deviceId();
        StringBuilder sb = new StringBuilder();
        for (String m : group.members) {
            boolean reachable = !m.equals(me) && mesh.reachablePeer(m) != null;
            sb.append(m.equals(me) ? "You" : senderName(m))
                    .append(m.equals(me) ? "" : reachable ? "  · reachable" : "  · not reachable")
                    .append('\n');
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Members of " + group.name)
                .setMessage(sb.toString().trim())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private String senderName(String deviceId) {
        String n = names.get(deviceId);
        if (n == null) {
            PeerDevice d = repo.getDevice(deviceId);
            n = d != null ? d.deviceName : deviceId;
            names.put(deviceId, n);
        }
        return n;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 11, 10, "Copy chat");
        menu.add(0, 12, 11, "Download chat");
        menu.add(0, 13, 12, "Delete chat");
        if (roomCode != null) {
            menu.add(0, 3, 0, "Room QR & invite link");
            menu.add(0, 4, 0, "Leave room");
        } else if (group != null) {
            menu.add(0, 2, 0, "Group members");
        } else if (!publicRoom) {
            menu.add(0, 1, 0, R.string.menu_security);
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else if (item.getItemId() == 11) {
            ChatTools.copyChat(this, repo, conversationId, String.valueOf(getTitle()));
            return true;
        } else if (item.getItemId() == 12) {
            ChatTools.startExport(this, repo, conversationId, String.valueOf(getTitle()));
            return true;
        } else if (item.getItemId() == 13) {
            ChatTools.confirmDeleteChat(this, repo, conversationId, String.valueOf(getTitle()), this::reload);
            return true;
        } else if (item.getItemId() == 3) {
            RoomDialogs.showRoomInvite(this, roomCode, "Room " + roomCode, null);
            return true;
        } else if (item.getItemId() == 4) {
            app.rooms().leave(roomCode);
            Toast.makeText(this, "You left room " + roomCode + ".", Toast.LENGTH_SHORT).show();
            finish();
            return true;
        } else if (item.getItemId() == 2) {
            showMembers();
            return true;
        } else if (item.getItemId() == 1) {
            startActivity(new Intent(this, SecurityActivity.class)
                    .putExtra(SecurityActivity.EXTRA_PEER_ID, conversationId));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onMeshStatusChanged() {
        updateHeader();
    }

    @Override
    public void onMeshConversationChanged(String id) {
        if (conversationId.equals(id)) {
            reload();
            markVisibleAsRead();
        }
    }

    @Override
    public void onMeshError(String message) {
        if (resumed) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        reload();
    }

    private final class MessagesAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return messages.size();
        }

        @Override
        public MessageRecord getItem(int position) {
            return messages.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return messages.get(position).outgoing ? 0 : 1;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            MessageRecord m = messages.get(position);
            View v = convertView != null ? convertView : getLayoutInflater().inflate(
                    m.outgoing ? R.layout.item_message_out : R.layout.item_message_in, parent, false);
            ((TextView) v.findViewById(R.id.msg_text)).setText(
                    m.text != null ? m.text : "[Could not decrypt on this phone]");
            String time = Ui.time(m.createdAt);
            String route = !m.isMesh() ? "  ·  direct BT" : m.hopCount > 1 ? "  ·  " + m.hopCount + " hops" : "";
            String meta;
            if (m.outgoing) {
                meta = time + "  ·  " + Ui.deliveryLabel(m.deliveryState) + (m.isMesh() ? "" : route);
            } else {
                meta = (publicRoom || group != null || roomCode != null ? senderName(m.senderId) + "  ·  " : "") + time + route;
            }
            ((TextView) v.findViewById(R.id.msg_meta)).setText(meta);
            return v;
        }
    }
}
