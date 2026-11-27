package com.encrynx.app.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;
import com.encrynx.app.R;
import com.encrynx.app.bluetooth.BluetoothChatService;
import com.encrynx.app.bluetooth.BluetoothChatService.ConnectionState;

import java.util.ArrayList;
import java.util.List;

/**
 * Device Discovery: Bluetooth state, scan action, nearby devices, selected device and Connect.
 * Navigation: Home → Device Discovery → select device → Connect → Chat.
 */
@SuppressLint("MissingPermission")
public class DeviceDiscoveryActivity extends Activity implements BluetoothChatService.Listener {

    private static final class DeviceItem {
        final BluetoothDevice device;
        String name;
        final boolean paired;

        DeviceItem(BluetoothDevice device, String name, boolean paired) {
            this.device = device;
            this.name = name;
            this.paired = paired;
        }
    }

    private BluetoothChatService chat;
    private BluetoothAdapter adapter;

    private View dot;
    private TextView status;
    private ProgressBar progress;
    private Button btnScan;
    private Button btnConnect;
    private TextView empty;
    private ListView listView;

    private final List<DeviceItem> items = new ArrayList<>();
    private DevicesAdapter listAdapter;
    private DeviceItem selected;
    private boolean connecting;
    private boolean receiverRegistered;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null) {
                    addOrUpdate(d, false);
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_STARTED.equals(action)) {
                progress.setVisibility(View.VISIBLE);
                setStatus("Scanning for nearby devices…", R.color.accent);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                progress.setVisibility(View.GONE);
                if (!connecting) {
                    setStatus("Scan finished · " + items.size() + " device(s). Select the other phone and tap Connect.",
                            R.color.ok);
                }
                updateEmptyState();
            } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (s == BluetoothAdapter.STATE_OFF) {
                    items.clear();
                    selected = null;
                    listAdapter.notifyDataSetChanged();
                    ensureReadyAndScan();
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_discovery);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        chat = EncrynxApp.get().chat();
        adapter = chat.adapter();

        dot = findViewById(R.id.discovery_dot);
        status = findViewById(R.id.discovery_status);
        progress = findViewById(R.id.scan_progress);
        btnScan = findViewById(R.id.btn_scan);
        btnConnect = findViewById(R.id.btn_connect);
        empty = findViewById(R.id.discovery_empty);
        listView = findViewById(R.id.device_list);

        listAdapter = new DevicesAdapter();
        listView.setAdapter(listAdapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            selected = items.get(position);
            listView.setItemChecked(position, true);
            btnConnect.setEnabled(!connecting);
            btnConnect.setText(getString(R.string.btn_connect) + " to " + selected.name);
        });
        btnScan.setOnClickListener(v -> ensureReadyAndScan());
        btnConnect.setOnClickListener(v -> connectSelected());

        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        registerReceiver(receiver, f);
        receiverRegistered = true;

        // Registered for the whole lifetime: the system pairing dialog pauses this screen.
        chat.addListener(this);
        ensureReadyAndScan();
    }

    @Override
    protected void onDestroy() {
        chat.removeListener(this);
        if (receiverRegistered) {
            unregisterReceiver(receiver);
        }
        if (adapter != null && Ui.hasBluetoothPermissions(this)) {
            try {
                adapter.cancelDiscovery();
            } catch (SecurityException ignored) {
            }
        }
        super.onDestroy();
    }

    /** Walks the user through each requirement, then starts a scan. */
    private void ensureReadyAndScan() {
        if (adapter == null) {
            setStatus("This phone does not support Bluetooth.", R.color.error);
            btnScan.setEnabled(false);
            return;
        }
        if (!Ui.hasBluetoothPermissions(this)) {
            setStatus("ENCRYNX needs Bluetooth permission to find nearby phones.", R.color.warn);
            btnScan.setText(R.string.btn_grant);
            Ui.requestBluetoothPermissions(this);
            return;
        }
        if (!adapter.isEnabled()) {
            setStatus("Bluetooth is off.", R.color.idle);
            btnScan.setText(R.string.btn_turn_on);
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), Ui.REQ_ENABLE_BT);
            return;
        }
        btnScan.setText(R.string.btn_scan_again);
        chat.startListening();
        loadPairedDevices();
        startScan();
    }

    private void loadPairedDevices() {
        for (BluetoothDevice d : adapter.getBondedDevices()) {
            addOrUpdate(d, true);
        }
    }

    private void startScan() {
        if (adapter.isDiscovering()) {
            adapter.cancelDiscovery();
        }
        if (!adapter.startDiscovery()) {
            String hint = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    ? " On Android 11 and older, also turn on Location and try again."
                    : "";
            setStatus("Could not start scanning." + hint, R.color.error);
        }
        updateEmptyState();
    }

    private void addOrUpdate(BluetoothDevice d, boolean paired) {
        String name;
        try {
            name = d.getName();
        } catch (SecurityException e) {
            name = null;
        }
        if (name == null || name.trim().isEmpty()) {
            name = "Unnamed device";
        }
        for (DeviceItem item : items) {
            if (item.device.getAddress().equals(d.getAddress())) {
                item.name = name;
                listAdapter.notifyDataSetChanged();
                return;
            }
        }
        items.add(new DeviceItem(d, name, paired));
        listAdapter.notifyDataSetChanged();
        updateEmptyState();
    }

    private void updateEmptyState() {
        boolean scanning = adapter != null && Ui.hasBluetoothPermissions(this) && adapter.isDiscovering();
        empty.setVisibility(items.isEmpty() && !scanning ? View.VISIBLE : View.GONE);
    }

    private void connectSelected() {
        if (selected == null || connecting) {
            return;
        }
        if (!Ui.hasBluetoothPermissions(this) || !adapter.isEnabled()) {
            ensureReadyAndScan();
            return;
        }
        adapter.cancelDiscovery();
        connecting = true;
        btnConnect.setEnabled(false);
        btnConnect.setText(R.string.btn_connecting);
        progress.setVisibility(View.VISIBLE);
        setStatus("Connecting to " + selected.name + "… If a pairing request appears, accept it on both phones.",
                R.color.warn);
        chat.connect(selected.device);
    }

    private void resetConnectButton() {
        connecting = false;
        progress.setVisibility(View.GONE);
        btnConnect.setEnabled(selected != null);
        btnConnect.setText(selected == null ? getString(R.string.btn_connect)
                : getString(R.string.btn_connect) + " to " + selected.name);
    }

    private void setStatus(String text, int colorRes) {
        status.setText(text);
        Ui.setDot(dot, colorRes);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == Ui.REQ_ENABLE_BT) {
            if (resultCode == RESULT_OK) {
                ensureReadyAndScan();
            } else {
                setStatus("Bluetooth must be on to find nearby phones. Tap the button to try again.", R.color.warn);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != Ui.REQ_PERMISSIONS) {
            return;
        }
        if (Ui.allGranted(grantResults)) {
            ensureReadyAndScan();
            return;
        }
        setStatus(getString(R.string.perm_denied), R.color.error);
        btnScan.setText(R.string.btn_grant);
        boolean permanentlyDenied = false;
        for (String p : permissions) {
            if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    && !shouldShowRequestPermissionRationale(p)) {
                permanentlyDenied = true;
            }
        }
        if (permanentlyDenied) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.btn_grant)
                    .setMessage(R.string.perm_denied)
                    .setPositiveButton(R.string.open_settings, (d, w) -> startActivity(
                            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", getPackageName(), null))))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ service callbacks

    @Override
    public void onConnectionStateChanged(ConnectionState state) {
        if (!connecting) {
            return;
        }
        if (state == ConnectionState.HANDSHAKING) {
            setStatus("Connected. Verifying the other phone's identity…", R.color.warn);
        } else if (state == ConnectionState.SECURE) {
            BluetoothChatService.PeerInfo p = chat.getPeer();
            connecting = false;
            if (p != null) {
                startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_PEER_ID, p.deviceId));
                finish();
            }
        } else if (state == ConnectionState.NONE || state == ConnectionState.LISTENING) {
            resetConnectButton();
        }
    }

    @Override
    public void onConversationChanged(String peerDeviceId) {
    }

    @Override
    public void onError(String message) {
        setStatus(message, R.color.error);
        resetConnectButton();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ list adapter

    private final class DevicesAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public DeviceItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView
                    : getLayoutInflater().inflate(R.layout.item_device, parent, false);
            DeviceItem item = items.get(position);
            ((TextView) v.findViewById(R.id.device_name)).setText(item.name);
            ((TextView) v.findViewById(R.id.device_detail)).setText(
                    item.device.getAddress() + (item.paired ? "  ·  paired" : "  ·  nearby"));
            return v;
        }
    }
}
