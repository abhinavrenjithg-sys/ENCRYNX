package com.encrynx.app;

import android.app.Application;
import android.os.Build;

import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.data.EncrynxDatabase;
import com.encrynx.app.data.EncrynxRepository;
import com.encrynx.app.data.Models;
import com.encrynx.app.mesh.BleMeshService;
import com.encrynx.app.mesh.MeshStaticKey;
import com.encrynx.app.security.IdentityManager;
import com.encrynx.app.security.LocalVault;
import com.encrynx.app.security.MediaVault;
import com.encrynx.app.security.PeerVerificationStore;

/**
 * Application object: owns the long-lived modules so the Bluetooth connection survives
 * moving between screens.
 */
public class EncrynxApp extends Application {

    private static EncrynxApp instance;

    private IdentityManager identity;
    private EncrynxRepository repository;
    private BluetoothChatService chatService;
    private PeerVerificationStore verifications;
    private LocalVault vault;
    private MediaVault mediaVault;
    private com.encrynx.app.data.RoomMembership rooms;
    private com.encrynx.app.ui.MessageNotifier notifier;
    private BleMeshService mesh;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;

        String name = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        identity = new IdentityManager(name);
        vault = new LocalVault();
        repository = new EncrynxRepository(new EncrynxDatabase(this), vault, identity.deviceId());
        // The local device must exist in Device because Message rows reference it.
        repository.upsertDevice(identity.deviceId(), identity.deviceName(), identity.publicKey());
        // Pseudo-device that mesh public-room messages are addressed to.
        repository.upsertDevice(Models.BROADCAST_ID, "Mesh public room", null);
        verifications = new PeerVerificationStore(this);
        mediaVault = new MediaVault(this, vault);
        rooms = new com.encrynx.app.data.RoomMembership(this, repository);
        chatService = new BluetoothChatService(this, identity, repository, mediaVault);
        notifier = new com.encrynx.app.ui.MessageNotifier(this, repository);
        chatService.setIncomingListener(notifier);
        registerActivityLifecycleCallbacks(new ForegroundTracker());
    }

    /** Tells the mesh whether any ENCRYNX screen is visible, so it can save battery when none is. */
    private final class ForegroundTracker implements ActivityLifecycleCallbacks {
        private int started;

        @Override
        public void onActivityStarted(android.app.Activity a) {
            if (started++ == 0 && mesh != null) mesh.setForeground(true);
        }

        @Override
        public void onActivityStopped(android.app.Activity a) {
            if (started > 0 && --started == 0 && mesh != null) mesh.setForeground(false);
        }

        @Override
        public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
        }

        @Override
        public void onActivityResumed(android.app.Activity a) {
        }

        @Override
        public void onActivityPaused(android.app.Activity a) {
        }

        @Override
        public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {
        }

        @Override
        public void onActivityDestroyed(android.app.Activity a) {
        }
    }

    public static EncrynxApp get() {
        return instance;
    }

    public IdentityManager identity() {
        return identity;
    }

    public EncrynxRepository repository() {
        return repository;
    }

    public BluetoothChatService chat() {
        return chatService;
    }

    /** The BLE mesh transport, created on first use. Null only if its key could not be loaded. */
    public synchronized BleMeshService mesh() {
        if (mesh == null) {
            try {
                mesh = new BleMeshService(this, identity, repository, MeshStaticKey.loadOrCreate(this, vault));
                mesh.setRooms(rooms);
                mesh.setIncomingListener(notifier);
            } catch (java.security.GeneralSecurityException e) {
                android.util.Log.e("EncrynxApp", "mesh key unavailable", e);
                return null;
            }
        }
        return mesh;
    }

    public com.encrynx.app.ui.MessageNotifier notifier() {
        return notifier;
    }

    public com.encrynx.app.data.RoomMembership rooms() {
        return rooms;
    }

    public MediaVault media() {
        return mediaVault;
    }

    public PeerVerificationStore verifications() {
        return verifications;
    }
}
