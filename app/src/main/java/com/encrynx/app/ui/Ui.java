package com.encrynx.app.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;

import com.encrynx.app.R;
import com.encrynx.app.bluetooth.BluetoothChatService.ConnectionState;
import com.encrynx.app.data.Models.State;
import com.encrynx.app.security.Codec;

import java.text.DateFormat;
import java.util.Date;

/** Shared UI helpers: permissions, status dots, labels and time formatting. */
final class Ui {

    static final int REQ_PERMISSIONS = 41;
    static final int REQ_ENABLE_BT = 42;

    private Ui() {
    }

    /** Runtime permissions needed for discovery and connection on this Android version. */
    static String[] bluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
            };
        }
        // Android 8–11: discovery results require location permission.
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    static boolean hasBluetoothPermissions(Context c) {
        for (String p : bluetoothPermissions()) {
            if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    static void requestBluetoothPermissions(Activity a) {
        a.requestPermissions(bluetoothPermissions(), REQ_PERMISSIONS);
    }

    static boolean allGranted(int[] results) {
        if (results.length == 0) {
            return false;
        }
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    /**
     * Starts the BLE mesh, first asking for permission or for Bluetooth to be turned on if needed.
     * Returns true if the mesh is running or starting; false if the user was asked for something
     * (call again from onRequestPermissionsResult / onActivityResult).
     */
    static boolean ensureMesh(Activity a, com.encrynx.app.mesh.BleMeshService mesh) {
        if (mesh == null) {
            return false;
        }
        if (!hasBluetoothPermissions(a)) {
            requestBluetoothPermissions(a);
            return false;
        }
        android.bluetooth.BluetoothAdapter adapter = com.encrynx.app.EncrynxApp.get().chat().adapter();
        if (adapter == null) {
            android.widget.Toast.makeText(a, "This phone does not support Bluetooth.",
                    android.widget.Toast.LENGTH_LONG).show();
            return false;
        }
        if (!adapter.isEnabled()) {
            a.startActivityForResult(new android.content.Intent(
                    android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            return false;
        }
        if (!mesh.isRunning()) {
            mesh.start();
        }
        return true;
    }

    static void setDot(View dot, int colorRes) {
        GradientDrawable d = (GradientDrawable) dot.getBackground().mutate();
        d.setColor(dot.getContext().getColor(colorRes));
    }

    static int stateColor(ConnectionState s) {
        switch (s) {
            case SECURE:
                return R.color.ok;
            case CONNECTING:
            case HANDSHAKING:
                return R.color.warn;
            case LISTENING:
                return R.color.accent;
            default:
                return R.color.idle;
        }
    }

    static String stateLabel(ConnectionState s, String peerName) {
        switch (s) {
            case SECURE:
                return "Secure session with " + peerName;
            case HANDSHAKING:
                return "Verifying identity…";
            case CONNECTING:
                return "Connecting…";
            case LISTENING:
                return "Waiting for a connection";
            default:
                return "Not connected";
        }
    }

    static String deliveryLabel(String state) {
        if (state == null) {
            return "Unknown";
        }
        switch (state) {
            case State.PENDING:
                return "Sending…";
            case State.SENT:
                return "Sent";
            case State.DELIVERED:
                return "Delivered";
            case State.READ:
                return "Read";
            case State.FAILED:
                return "Not sent";
            case State.RECEIVED:
                return "Received";
            default:
                return state;
        }
    }

    static String time(String iso) {
        Date d = Codec.parseIso(iso);
        return d == null ? "" : DateFormat.getTimeInstance(DateFormat.SHORT).format(d);
    }

    static String dateTime(String iso) {
        Date d = Codec.parseIso(iso);
        return d == null ? "—" : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(d);
    }
}
