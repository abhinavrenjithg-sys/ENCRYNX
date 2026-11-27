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
import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.bluetooth.BluetoothChatService.ConnectionState;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;

import java.util.ArrayList;
import java.util.List;

/**
 * Chat: connected peer, conversation, message input and Send, with connection and delivery
 * indicators. Navigation: Chat → Message Details; Chat → Security &amp; Identity; Disconnect / Back.
 * Without a live connection it shows the saved (decrypted locally) history read-only.
 */
public class ChatActivity extends Activity implements BluetoothChatService.Listener {

    public static final String EXTRA_PEER_ID = "peer_id";

    private EncrynxApp app;
    private BluetoothChatService chat;
    private EncrynxRepository repo;
    private String peerId;

    private View dot;
    private TextView peerName;
    private TextView peerState;
    private TextView banner;
    private ListView list;
    private EditText input;
    private Button btnSend;

    private final List<MessageRecord> messages = new ArrayList<>();
    private MessagesAdapter adapter;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = EncrynxApp.get();
        chat = app.chat();
        repo = app.repository();

        peerId = getIntent().getStringExtra(EXTRA_PEER_ID);
        if (peerId == null && chat.getPeer() != null) {
            peerId = chat.getPeer().deviceId;
        }
        if (peerId == null) {
            finish();
            return;
        }

        setContentView(R.layout.activity_chat);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        dot = findViewById(R.id.chat_dot);
        peerName = findViewById(R.id.chat_peer_name);
        peerState = findViewById(R.id.chat_peer_state);
        banner = findViewById(R.id.chat_banner);
        list = findViewById(R.id.message_list);
        input = findViewById(R.id.message_input);
        btnSend = findViewById(R.id.btn_send);

        adapter = new MessagesAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) ->
                startActivity(new Intent(this, MessageDetailsActivity.class)
                        .putExtra(MessageDetailsActivity.EXTRA_MESSAGE_ID, messages.get(position).messageId)));
        btnSend.setOnClickListener(v -> send());

        chat.addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateConnectionUi();
        reload();
        markVisibleAsRead();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (chat != null) {
            chat.removeListener(this);
        }
        super.onDestroy();
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        if (!chat.isConnectedTo(peerId)) {
            Toast.makeText(this, "Not connected to this device.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chat.sendText(text) != null) {
            input.setText("");
            reload();
        }
    }

    private void reload() {
        messages.clear();
        messages.addAll(repo.getConversation(peerId));
        adapter.notifyDataSetChanged();
        if (!messages.isEmpty()) {
            list.setSelection(messages.size() - 1);
        }
    }

    /** Incoming messages count as read only while this screen is actually visible. */
    private void markVisibleAsRead() {
        if (!resumed) {
            return;
        }
        List<String> ids = repo.markIncomingRead(peerId);
        if (!ids.isEmpty()) {
            if (chat.isConnectedTo(peerId)) {
                chat.sendReadReceipts(ids);
            }
            reload();
        }
    }

    private void updateConnectionUi() {
        PeerDevice device = repo.getDevice(peerId);
        boolean connected = chat.isConnectedTo(peerId);
        String name = device != null ? device.deviceName : "Unknown device";
        peerName.setText(name);
        setTitle(name);

        ConnectionState s = connected ? ConnectionState.SECURE : chat.getState();
        if (connected) {
            peerState.setText("Connected · encrypted session (AES-256-GCM)");
            Ui.setDot(dot, R.color.ok);
        } else {
            peerState.setText(s == ConnectionState.CONNECTING || s == ConnectionState.HANDSHAKING
                    ? "Connecting…" : "Not connected");
            Ui.setDot(dot, Ui.stateColor(s == ConnectionState.SECURE ? ConnectionState.NONE : s));
        }
        input.setEnabled(connected);
        btnSend.setEnabled(connected);

        boolean verified = device != null && app.verifications().isVerified(peerId, device.publicKey);
        if (!connected) {
            banner.setText("Not connected — showing saved history. Reconnect from Device Discovery to send.");
            banner.setVisibility(View.VISIBLE);
        } else if (!verified) {
            banner.setText("Identity not verified yet. Compare fingerprints in Security & identity (⋮ menu).");
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
        invalidateOptionsMenu();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.chat_menu, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        menu.findItem(R.id.action_disconnect).setVisible(chat.isConnectedTo(peerId));
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        } else if (id == R.id.action_security) {
            startActivity(new Intent(this, SecurityActivity.class).putExtra(SecurityActivity.EXTRA_PEER_ID, peerId));
            return true;
        } else if (id == R.id.action_disconnect) {
            chat.disconnect();
            updateConnectionUi();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ service callbacks

    @Override
    public void onConnectionStateChanged(ConnectionState state) {
        updateConnectionUi();
    }

    @Override
    public void onConversationChanged(String peerDeviceId) {
        if (peerId.equals(peerDeviceId)) {
            reload();
            markVisibleAsRead();
        }
    }

    @Override
    public void onError(String message) {
        if (resumed) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ list adapter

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
            TextView text = v.findViewById(R.id.msg_text);
            TextView meta = v.findViewById(R.id.msg_meta);
            text.setText(m.text != null ? m.text : "[Could not decrypt on this phone]");
            String time = Ui.time(m.createdAt);
            meta.setText(m.outgoing ? time + "  ·  " + Ui.deliveryLabel(m.deliveryState) : time);
            return v;
        }
    }
}
