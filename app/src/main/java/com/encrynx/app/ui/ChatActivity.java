package com.encrynx.app.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.bluetooth.BluetoothChatService.ConnectionState;
import com.encrynx.app.bluetooth.MediaTransfer;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chat: connected peer, conversation, message input and Send, with connection and delivery
 * indicators. Navigation: Chat → Message Details; Chat → Security &amp; Identity; Disconnect / Back.
 * Without a live connection it shows the saved (decrypted locally) history read-only.
 *
 * <p>Phase 1: the photo button sends a compressed JPEG and the microphone button records a voice
 * note (tap to start, tap again to send). Tap a photo to view it, tap a voice note to play it,
 * long-press any message for its security details.</p>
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
    private ImageButton btnAttach;
    private ImageButton btnVoice;

    private static final int REQ_PICK_PHOTO = 41;
    private static final int REQ_MIC = 42;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private MediaHelper.VoiceRecorder recorder;
    private final MediaHelper.VoicePlayer player = new MediaHelper.VoicePlayer();
    private final Runnable recordTick = new Runnable() {
        @Override
        public void run() {
            if (recorder != null && recorder.isRecording()) {
                long s = recorder.elapsedMs() / 1000;
                input.setHint("Recording… " + (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60) + "  ·  tap ■ to send");
                ui.postDelayed(this, 500);
            }
        }
    };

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
        btnAttach = findViewById(R.id.btn_attach);
        btnVoice = findViewById(R.id.btn_voice);
        btnAttach.setVisibility(View.VISIBLE);
        btnVoice.setVisibility(View.VISIBLE);
        recorder = new MediaHelper.VoiceRecorder(this);

        adapter = new MessagesAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> openMessage(messages.get(position)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            ChatTools.messageMenu(this, repo, messages.get(position), this::reload);
            return true;
        });
        btnSend.setOnClickListener(v -> send());
        btnAttach.setOnClickListener(v -> pickPhoto());
        btnVoice.setOnClickListener(v -> toggleRecording());

        chat.addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        app.notifier().setVisibleConversation(peerId);
        updateConnectionUi();
        reload();
        markVisibleAsRead();
    }

    @Override
    protected void onPause() {
        resumed = false;
        app.notifier().setVisibleConversation(null);
        if (recorder != null && recorder.isRecording()) {
            recorder.cancel(); // never keep the microphone on in the background
            recordingStopped();
            Toast.makeText(this, "Recording cancelled.", Toast.LENGTH_SHORT).show();
        }
        player.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (chat != null) {
            chat.removeListener(this);
        }
        worker.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ photos & voice

    private void pickPhoto() {
        if (!chat.isConnectedTo(peerId)) {
            Toast.makeText(this, "Not connected to this device.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "Choose a photo"), REQ_PICK_PHOTO);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (ChatTools.onExportResult(this, requestCode, resultCode, data, repo, peerId, chatTitle())) {
            return;
        }
        if (requestCode != REQ_PICK_PHOTO || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        Toast.makeText(this, "Preparing photo…", Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            try {
                final byte[] jpeg = MediaHelper.compressPhoto(this, uri);
                ui.post(() -> {
                    if (chat.sendMedia(MediaTransfer.KIND_IMAGE, "image/jpeg", jpeg, 0) != null) {
                        Toast.makeText(this, "Sending photo (" + (jpeg.length / 1024) + " KB, encrypted)…",
                                Toast.LENGTH_SHORT).show();
                        reload();
                    }
                });
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "This photo could not be sent.", Toast.LENGTH_LONG).show());
            }
        });
    }

    private void toggleRecording() {
        if (recorder.isRecording()) {
            finishRecording();
            return;
        }
        if (!chat.isConnectedTo(peerId)) {
            Toast.makeText(this, "Not connected to this device.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        player.stop();
        try {
            recorder.start(this, () -> ui.post(this::finishRecording));
        } catch (Exception e) {
            Toast.makeText(this, "Could not start the microphone.", Toast.LENGTH_LONG).show();
            return;
        }
        btnVoice.setImageResource(R.drawable.ic_stop);
        btnVoice.setContentDescription("Stop and send voice note");
        input.setEnabled(false);
        btnAttach.setEnabled(false);
        ui.post(recordTick);
    }

    private void finishRecording() {
        if (!recorder.isRecording()) {
            return;
        }
        MediaHelper.VoiceRecorder.Result r = recorder.stop();
        recordingStopped();
        if (r == null) {
            Toast.makeText(this, "Voice note too short — hold on a little longer.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chat.sendMedia(MediaTransfer.KIND_VOICE, "audio/mp4", r.data, r.durationMs) != null) {
            reload();
        }
    }

    private void recordingStopped() {
        ui.removeCallbacks(recordTick);
        btnVoice.setImageResource(R.drawable.ic_mic);
        btnVoice.setContentDescription("Record a voice note");
        input.setHint(R.string.hint_message);
        updateConnectionUi();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                toggleRecording();
            } else {
                Toast.makeText(this, "Microphone permission is needed for voice notes.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void openMessage(MessageRecord m) {
        if (MediaTransfer.KIND_IMAGE.equals(m.mediaKind)) {
            startActivity(new Intent(this, ImageViewActivity.class)
                    .putExtra(ImageViewActivity.EXTRA_MESSAGE_ID, m.messageId));
        } else if (MediaTransfer.KIND_VOICE.equals(m.mediaKind)) {
            if (m.messageId.equals(player.playingId())) {
                player.stop();
                adapter.notifyDataSetChanged();
                return;
            }
            try {
                byte[] audio = app.media().load(m.messageId);
                if (audio == null) {
                    throw new IllegalStateException("missing");
                }
                player.play(m.messageId, audio, () -> ui.post(adapter::notifyDataSetChanged));
                adapter.notifyDataSetChanged();
            } catch (Exception e) {
                Toast.makeText(this, "This voice note could not be played.", Toast.LENGTH_LONG).show();
            }
        } else {
            startActivity(new Intent(this, MessageDetailsActivity.class)
                    .putExtra(MessageDetailsActivity.EXTRA_MESSAGE_ID, m.messageId));
        }
    }

    /** Decrypts and decodes a photo thumbnail off the main thread. */
    private void bindThumb(final ImageView view, final String messageId) {
        view.setTag(messageId);
        Bitmap cached = thumbs.get(messageId);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        worker.execute(() -> {
            Bitmap b = null;
            try {
                byte[] jpeg = app.media().load(messageId);
                if (jpeg != null) b = MediaHelper.decodeSampled(jpeg, 480);
            } catch (Exception ignored) {
            }
            final Bitmap bmp = b;
            ui.post(() -> {
                if (bmp != null) thumbs.put(messageId, bmp);
                if (messageId.equals(view.getTag())) view.setImageBitmap(bmp);
            });
        });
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

    private String chatTitle() {
        PeerDevice d = repo.getDevice(peerId);
        return d != null ? d.deviceName : peerId;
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
        boolean recording = recorder != null && recorder.isRecording();
        input.setEnabled(connected && !recording);
        btnSend.setEnabled(connected && !recording);
        btnAttach.setEnabled(connected && !recording);
        btnVoice.setEnabled(connected);
        btnAttach.setAlpha(connected ? 1f : 0.4f);
        btnVoice.setAlpha(connected ? 1f : 0.4f);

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
        } else if (id == R.id.action_copy_chat) {
            ChatTools.copyChat(this, repo, peerId, chatTitle());
            return true;
        } else if (id == R.id.action_export_chat) {
            ChatTools.startExport(this, repo, peerId, chatTitle());
            return true;
        } else if (id == R.id.action_delete_chat) {
            ChatTools.confirmDeleteChat(this, repo, peerId, chatTitle(), this::reload);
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
            ImageView image = v.findViewById(R.id.msg_image);
            String body = m.text != null ? m.text : "[Could not decrypt on this phone]";
            if (MediaTransfer.KIND_IMAGE.equals(m.mediaKind)) {
                image.setVisibility(View.VISIBLE);
                bindThumb(image, m.messageId);
                body = "Photo · tap to view";
            } else {
                image.setVisibility(View.GONE);
                image.setTag(null);
                if (MediaTransfer.KIND_VOICE.equals(m.mediaKind)) {
                    boolean playing = m.messageId.equals(player.playingId());
                    body = (playing ? "■  Playing " : "▶  ") + MediaTransfer.label(m.mediaKind, m.mediaDurationMs);
                }
            }
            text.setText(body);
            String time = Ui.time(m.createdAt);
            meta.setText(m.outgoing ? time + "  ·  " + Ui.deliveryLabel(m.deliveryState) : time);
            return v;
        }
    }
}
