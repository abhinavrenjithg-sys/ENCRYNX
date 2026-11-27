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
        chatService = new BluetoothChatService(this, identity, repository);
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
            } catch (java.security.GeneralSecurityException e) {
                android.util.Log.e("EncrynxApp", "mesh key unavailable", e);
                return null;
            }
        }
        return mesh;
    }

    public PeerVerificationStore verifications() {
        return verifications;
    }
}
