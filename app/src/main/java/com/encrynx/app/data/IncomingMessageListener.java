package com.encrynx.app.data;

/** Told about every new incoming message after it has been verified and saved (Phase 1). */
public interface IncomingMessageListener {
    /**
     * @param conversationId    peer device ID, group ID, room ID or the public-room ID
     * @param senderId          device that sent it
     * @param preview           text to show (the message, or "Photo" / "Voice note")
     * @param directBluetooth   true for the paired Bluetooth chat, false for the mesh
     */
    void onIncomingMessage(String conversationId, String senderId, String preview, boolean directBluetooth);
}
