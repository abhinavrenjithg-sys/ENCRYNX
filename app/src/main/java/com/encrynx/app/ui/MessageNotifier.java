package com.encrynx.app.ui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.encrynx.app.R;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.IncomingMessageListener;
import com.encrynx.app.data.Models;
import com.encrynx.app.data.Models.PeerDevice;

/**
 * Shows a notification when a message arrives and that chat is not on screen (Phase 1).
 * On the lock screen only "New encrypted message" is shown; the text appears after unlocking.
 */
public final class MessageNotifier implements IncomingMessageListener {

    private static final String CHANNEL = "messages";

    private final Context ctx;
    private final EncrynxRepository repo;
    /** The conversation currently open on screen, or null. */
    private volatile String visibleConversation;

    public MessageNotifier(Context context, EncrynxRepository repo) {
        this.ctx = context.getApplicationContext();
        this.repo = repo;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("New ENCRYNX messages");
        ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) nm.createNotificationChannel(ch);
    }

    /** Chat screens call this in onResume (with their ID) and onPause (with null). */
    public void setVisibleConversation(String conversationId) {
        visibleConversation = conversationId;
        if (conversationId != null) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(conversationId.hashCode());
        }
    }

    private String name(String id) {
        PeerDevice d = repo.getDevice(id);
        return d != null ? d.deviceName : "Unknown device";
    }

    @Override
    public void onIncomingMessage(String conversationId, String senderId, String preview, boolean directBluetooth) {
        if (conversationId.equals(visibleConversation)) {
            return; // the user is already looking at this chat
        }
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        String sender = name(senderId);
        String title;
        if (Models.isGroupId(conversationId) || Models.isRoomId(conversationId)) {
            title = sender + " · " + name(conversationId);
        } else if (Models.BROADCAST_ID.equals(conversationId)) {
            title = sender + " · public room";
        } else {
            title = sender;
        }
        Intent open = directBluetooth
                ? new Intent(ctx, ChatActivity.class).putExtra(ChatActivity.EXTRA_PEER_ID, conversationId)
                : new Intent(ctx, MeshChatActivity.class).putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, conversationId);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, conversationId.hashCode(), open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification publicVersion = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_chat)
                .setContentTitle("ENCRYNX")
                .setContentText("New encrypted message")
                .build();
        Notification n = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_chat)
                .setColor(ctx.getColor(R.color.accent))
                .setContentTitle(title)
                .setContentText(preview)
                .setStyle(new Notification.BigTextStyle().bigText(preview))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(conversationId.hashCode(), n);
    }
}
