package com.rgbklavye.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;

@SuppressLint("MissingPermission")
public class MainActivity extends Activity {

    private static final int REQ_BT_PERMS = 1001;

    // Standart USB HID Klavye Tanimlayicisi (Ayni anda 6 tus + Modifier destekli)
    private static final byte[] HID_REPORT_DESC = new byte[] {
        (byte) 0x05, (byte) 0x01, // Usage Page (Generic Desktop)
        (byte) 0x09, (byte) 0x06, // Usage (Keyboard)
        (byte) 0xA1, (byte) 0x01, // Collection (Application)
        (byte) 0x05, (byte) 0x07, //   Usage Page (Key Codes)
        (byte) 0x19, (byte) 0xE0, //   Usage Minimum (224)
        (byte) 0x29, (byte) 0xE7, //   Usage Maximum (231)
        (byte) 0x15, (byte) 0x00, //   Logical Minimum (0)
        (byte) 0x25, (byte) 0x01, //   Logical Maximum (1)
        (byte) 0x75, (byte) 0x01, //   Report Size (1)
        (byte) 0x95, (byte) 0x08, //   Report Count (8)
        (byte) 0x81, (byte) 0x02, //   Input (Data, Variable, Absolute)
        (byte) 0x95, (byte) 0x01, //   Report Count (1)
        (byte) 0x75, (byte) 0x08, //   Report Size (8)
        (byte) 0x81, (byte) 0x01, //   Input (Constant)
        (byte) 0x95, (byte) 0x06, //   Report Count (6)
        (byte) 0x75, (byte) 0x08, //   Report Size (8)
        (byte) 0x15, (byte) 0x00, //   Logical Minimum (0)
        (byte) 0x25, (byte) 0x65, //   Logical Maximum (101)
        (byte) 0x05, (byte) 0x07, //   Usage Page (Key Codes)
        (byte) 0x19, (byte) 0x00, //   Usage Minimum (0)
        (byte) 0x29, (byte) 0x65, //   Usage Maximum (101)
        (byte) 0x81, (byte) 0x00, //   Input (Data, Array)
        (byte) 0xC0               // End Collection
    };

    private WebView webView;
    private BluetoothAdapter btAdapter;
    private BluetoothHidDevice hidDevice;
    private BluetoothDevice connectedDevice;
    private int activeModifiers = 0;
    private final LinkedHashSet<Integer> activeKeys = new LinkedHashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUI();

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        webView.setOnLongClickListener(v -> true);
        webView.setLongClickable(false);
        webView.addJavascriptInterface(new HidBridge(), "AndroidHID");
        webView.loadUrl("file:///android_asset/index.html");
        setContentView(webView);

        BluetoothManager btManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (btManager != null) {
            btAdapter = btManager.getAdapter();
        }
        checkPermissionsAndInit();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUI();
    }

    private void hideSystemUI() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        );
    }

    private void checkPermissionsAndInit() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            List<String> needed = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_SCAN);

            if (!needed.isEmpty()) {
                requestPermissions(needed.toArray(new String[0]), REQ_BT_PERMS);
                return;
            }
        }
        initHidProfile();
    }

    @Override
    public void onRequestPermissionsResult(int reqCode, String[] perms, int[] results) {
        super.onRequestPermissionsResult(reqCode, perms, results);
        if (reqCode == REQ_BT_PERMS) {
            initHidProfile();
        }
    }

    private void initHidProfile() {
        if (btAdapter == null || !btAdapter.isEnabled()) {
            updateUiStatus("Bluetooth kapalı! Lütfen açın.", false);
            return;
        }
        boolean ok = btAdapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hidDevice = (BluetoothHidDevice) proxy;
                    registerHidApp();
                }
            }
            @Override
            public void onServiceDisconnected(int profile) {
                hidDevice = null;
                connectedDevice = null;
                updateUiStatus("HID servisi kesildi", false);
            }
        }, BluetoothProfile.HID_DEVICE);

        if (!ok) {
            updateUiStatus("Cihaz Bluetooth HID desteklemiyor", false);
        }
    }

    private void registerHidApp() {
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
            "RGB Oyun Klavyesi",
            "Android TV Kablosuz Oyun Klavyesi",
            "CustomHID",
            BluetoothHidDevice.SUBCLASS1_KEYBOARD,
            HID_REPORT_DESC
        );

        boolean registered = hidDevice.registerApp(sdp, null, null, Executors.newCachedThreadPool(),
            new BluetoothHidDevice.Callback() {
                @Override
                public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isReg) {
                    if (isReg) {
                        updateUiStatus("Hazır - TV'ye Bağlanın", false);
                    } else {
                        updateUiStatus("HID kaydı başarısız", false);
                    }
                }

                @Override
                public void onConnectionStateChanged(BluetoothDevice device, int state) {
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        connectedDevice = device;
                        String name = device.getName() != null ? device.getName() : device.getAddress();
                        updateUiStatus("Bağlı: " + name, true);
                    } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                        connectedDevice = null;
                        activeKeys.clear();
                        activeModifiers = 0;
                        updateUiStatus("Bağlantı kesildi", false);
                    }
                }
            });

        if (!registered) {
            updateUiStatus("HID profili başlatılamadı", false);
        }
    }

    private synchronized void sendReport() {
        if (hidDevice == null || connectedDevice == null) return;
        byte[] report = new byte[8];
        report[0] = (byte) activeModifiers;
        report[1] = 0;
        int i = 2;
        for (int key : activeKeys) {
            if (i >= 8) break;
            report[i++] = (byte) key;
        }
        hidDevice.sendReport(connectedDevice, 0, report);
    }

    private void updateUiStatus(String text, boolean connected) {
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(
                    "window.onHidStatus && window.onHidStatus(" + JSONObject.quote(text) + "," + connected + ")",
                    null
                );
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (hidDevice != null) {
            hidDevice.unregisterApp();
            btAdapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice);
        }
    }

    public class HidBridge {
        @JavascriptInterface
        public void keyDown(int hidCode, int modifierBit) {
            synchronized (MainActivity.this) {
                if (modifierBit != 0) activeModifiers |= modifierBit;
                if (hidCode != 0) activeKeys.add(hidCode);
                sendReport();
            }
        }

        @JavascriptInterface
        public void keyUp(int hidCode, int modifierBit) {
            synchronized (MainActivity.this) {
                if (modifierBit != 0) activeModifiers &= ~modifierBit;
                if (hidCode != 0) activeKeys.remove(hidCode);
                sendReport();
            }
        }

        @JavascriptInterface
        public void releaseAll() {
            synchronized (MainActivity.this) {
                activeModifiers = 0;
                activeKeys.clear();
                sendReport();
            }
        }

        @JavascriptInterface
        public String getPairedDevices() {
            JSONArray arr = new JSONArray();
            if (btAdapter != null) {
                Set<BluetoothDevice> bonded = btAdapter.getBondedDevices();
                if (bonded != null) {
                    for (BluetoothDevice d : bonded) {
                        try {
                            JSONObject o = new JSONObject();
                            o.put("name", d.getName() != null ? d.getName() : "Bilinmeyen Cihaz");
                            o.put("address", d.getAddress());
                            arr.put(o);
                        } catch (Exception ignored) {}
                    }
                }
            }
            return arr.toString();
        }

        @JavascriptInterface
        public void connectDevice(String address) {
            if (btAdapter == null || hidDevice == null) {
                updateUiStatus("Bluetooth HID hazır değil", false);
                return;
            }
            try {
                BluetoothDevice device = btAdapter.getRemoteDevice(address);
                updateUiStatus("Bağlanıyor...", false);
                hidDevice.connect(device);
            } catch (Exception e) {
                updateUiStatus("Bağlantı hatası", false);
            }
        }

        @JavascriptInterface
        public void makeDiscoverable() {
            runOnUiThread(() -> {
                Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
                startActivity(i);
            });
        }
    }
}
