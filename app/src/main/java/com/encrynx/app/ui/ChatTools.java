package com.encrynx.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.security.Codec;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Copy, download and delete for a conversation, shared by the direct chat and mesh chat screens.
 * Deleting only removes this phone's copy; the other device keeps its own.
 */
final class ChatTools {

    static final int REQ_EXPORT_CHAT = 7301;

    private ChatTools() {
    }

    /** Plain-text transcript of a conversation, or null when it has no messages. */
    static String transcript(EncrynxRepository repo, String conversationId, String title) {
        List<MessageRecord> messages = repo.getConversation(conversationId);
        if (messages.isEmpty()) {
            return null;
        }
        SimpleDateFormat time = new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        sb.append("ENCRYNX chat · ").append(title).append('\n');
        sb.append("Exported ").append(time.format(new Date())).append(" · ")
                .append(messages.size()).append(" messages\n\n");
        for (MessageRecord m : messages) {
            Date when = Codec.parseIso(m.createdAt);
            String who = m.outgoing ? "You" : nameOf(repo, m.senderId, title);
            String body = m.text == null ? "[could not decrypt]" : m.mediaKind != null ? "[" + m.text + "]" : m.text;
            sb.append('[').append(when == null ? m.createdAt : time.format(when)).append("] ")
                    .append(who).append(": ").append(body).append('\n');
        }
        return sb.toString();
    }

    private static String nameOf(EncrynxRepository repo, String deviceId, String fallback) {
        PeerDevice d = repo.getDevice(deviceId);
        return d != null ? d.deviceName : fallback;
    }

    static void copyChat(Activity a, EncrynxRepository repo, String conversationId, String title) {
        String text = transcript(repo, conversationId, title);
        if (text == null) {
            Toast.makeText(a, "There are no messages to copy.", Toast.LENGTH_SHORT).show();
            return;
        }
        copy(a, "ENCRYNX chat", text);
        Toast.makeText(a, "Chat copied.", Toast.LENGTH_SHORT).show();
    }

    static void copy(Context c, String label, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    /** Opens the system "save as" screen; the activity forwards the result to {@link #onExportResult}. */
    static void startExport(Activity a, EncrynxRepository repo, String conversationId, String title) {
        if (repo.getConversation(conversationId).isEmpty()) {
            Toast.makeText(a, "There are no messages to download.", Toast.LENGTH_SHORT).show();
            return;
        }
        String safe = title.replaceAll("[\\\\/:*?\"<>|]", "_");
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "ENCRYNX chat - " + safe + " - " + day + ".txt");
        try {
            a.startActivityForResult(i, REQ_EXPORT_CHAT);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(a, "This phone has no file picker to save the chat.", Toast.LENGTH_LONG).show();
        }
    }

    /** @return true if the result was an export result (handled here). */
    static boolean onExportResult(Activity a, int requestCode, int resultCode, Intent data,
                                  EncrynxRepository repo, String conversationId, String title) {
        if (requestCode != REQ_EXPORT_CHAT) {
            return false;
        }
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return true;
        }
        Uri uri = data.getData();
        String text = transcript(repo, conversationId, title);
        if (text == null) {
            return true;
        }
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new java.io.IOException("No output stream");
            out.write(text.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(a, "Chat downloaded. The file is not encrypted.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(a, "The chat couldn't be saved there.", Toast.LENGTH_LONG).show();
        }
        return true;
    }

    static void confirmDeleteChat(Activity a, EncrynxRepository repo, String conversationId, String title,
                                  Runnable after) {
        if (repo.getConversation(conversationId).isEmpty()) {
            Toast.makeText(a, "There are no messages to delete.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle("Delete chat?")
                .setMessage("Delete all messages, photos and voice notes in “" + title
                        + "” from this phone? This can't be undone. The other device keeps its copy.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Delete", (d, w) -> {
                    List<String> ids = repo.deleteConversation(conversationId);
                    for (String id : ids) {
                        EncrynxApp.get().media().delete(id);
                    }
                    Toast.makeText(a, "Deleted " + ids.size() + (ids.size() == 1 ? " message." : " messages."),
                            Toast.LENGTH_SHORT).show();
                    after.run();
                })
                .show();
    }

    /** Long-press menu for one message. */
    static void messageMenu(Activity a, EncrynxRepository repo, MessageRecord m, Runnable after) {
        CharSequence[] items = {"Copy text", "Message details", "Delete from this phone"};
        new AlertDialog.Builder(a)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (m.text == null) {
                            Toast.makeText(a, "This message could not be decrypted.", Toast.LENGTH_SHORT).show();
                        } else {
                            copy(a, "ENCRYNX message", m.text);
                            Toast.makeText(a, "Message copied.", Toast.LENGTH_SHORT).show();
                        }
                    } else if (which == 1) {
                        a.startActivity(new Intent(a, MessageDetailsActivity.class)
                                .putExtra(MessageDetailsActivity.EXTRA_MESSAGE_ID, m.messageId));
                    } else {
                        new AlertDialog.Builder(a)
                                .setMessage("Delete this message from this phone? The other device keeps its copy.")
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton("Delete", (d2, w2) -> {
                                    for (String id : repo.deleteMessages(Collections.singletonList(m.messageId), "message")) {
                                        EncrynxApp.get().media().delete(id);
                                    }
                                    after.run();
                                })
                                .show();
                    }
                })
                .show();
    }
}
