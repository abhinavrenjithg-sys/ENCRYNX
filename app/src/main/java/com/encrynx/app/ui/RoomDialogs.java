package com.encrynx.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.mesh.MeshRooms;
import com.encrynx.app.security.RoomLink;
import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.BarcodeEncoder;

/** Room QR code, room links and the "join with code, link or QR" dialog (Phase 1). */
final class RoomDialogs {

    private RoomDialogs() {
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    /** Shows the room code, its QR code and buttons to share or copy the link. */
    static void showRoomInvite(Activity a, String code, String title, Runnable onOpen) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0);

        TextView big = new TextView(a);
        big.setText(code);
        big.setTextSize(44);
        big.setLetterSpacing(0.3f);
        big.setGravity(Gravity.CENTER);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(big);

        try {
            Bitmap qr = new BarcodeEncoder().encodeBitmap(RoomLink.appLink(code), BarcodeFormat.QR_CODE, 640, 640);
            ImageView image = new ImageView(a);
            image.setImageBitmap(qr);
            image.setContentDescription("QR code for room " + code);
            box.addView(image, new LinearLayout.LayoutParams(dp(a, 220), dp(a, 220)));
        } catch (Exception ignored) {
            // The code and link still work without the picture.
        }

        TextView hint = new TextView(a);
        hint.setText("Scan this QR in ENCRYNX, open the link, or type the code in Join room. Anyone with the code can read the room.");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(a, 6), 0, 0);
        box.addView(hint);

        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle(title)
                .setView(box)
                .setNeutralButton("Share link", (d, w) -> a.startActivity(Intent.createChooser(
                        new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "Join my ENCRYNX room")
                                .putExtra(Intent.EXTRA_TEXT, RoomLink.shareText(code)), "Share room link")))
                .setNegativeButton("Copy link", (d, w) -> {
                    ChatTools.copy(a, "ENCRYNX room", RoomLink.webLink(code));
                    Toast.makeText(a, "Room link copied.", Toast.LENGTH_SHORT).show();
                });
        if (onOpen != null) {
            b.setPositiveButton("Open room", (d, w) -> onOpen.run());
        } else {
            b.setPositiveButton(android.R.string.ok, null);
        }
        b.show();
    }

    /** Join a room by typing a code, pasting a link, or scanning a QR code. */
    static void showJoin(Activity a) {
        final EditText in = new EditText(a);
        in.setHint("1234 or paste a room link");
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        in.setSingleLine(true);
        in.setTextSize(22);
        in.setGravity(Gravity.CENTER);
        String clip = clipboardText(a);
        if (RoomLink.extract(clip) != null && !RoomLink.extract(clip).equals(clip.trim())) {
            in.setText(clip.trim());
        }
        LinearLayout box = new LinearLayout(a);
        box.setPadding(dp(a, 20), dp(a, 10), dp(a, 20), 0);
        box.addView(in, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(a)
                .setTitle("Join a room")
                .setMessage("Enter the 4-digit code or paste a room link.")
                .setView(box)
                .setNeutralButton("Scan QR", (d, w) -> a.startActivity(new Intent(a, QrConnectActivity.class)
                        .putExtra(QrConnectActivity.EXTRA_START_SCAN, true)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Join", (d, w) -> {
                    String code = RoomLink.extract(in.getText().toString());
                    if (code == null || !MeshRooms.isValidCode(code)) {
                        Toast.makeText(a, "Enter 4 digits or paste an ENCRYNX room link.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    joinAndOpen(a, code);
                })
                .show();
    }

    static void joinAndOpen(Activity a, String code) {
        EncrynxApp app = EncrynxApp.get();
        app.rooms().join(code);
        if (app.mesh() != null) {
            Ui.ensureMesh(a, app.mesh());
        }
        Toast.makeText(a, "Joined room " + code + ".", Toast.LENGTH_SHORT).show();
        a.startActivity(new Intent(a, MeshChatActivity.class)
                .putExtra(MeshChatActivity.EXTRA_CONVERSATION_ID, MeshRooms.conversationId(code)));
    }

    private static String clipboardText(Activity a) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) a.getSystemService(Activity.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                || cm.getPrimaryClip().getItemCount() == 0) {
            return "";
        }
        CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(a);
        return t == null ? "" : t.toString();
    }
}
