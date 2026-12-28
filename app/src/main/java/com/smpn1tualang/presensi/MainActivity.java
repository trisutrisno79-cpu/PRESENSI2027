package com.smpn1tualang.presensi;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.Settings;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final String TARGET_URL = "https://tesapp.smpn1tualang.id/";
    private static final int PERMISSION_REQUEST_CODE = 101;

    private WebView webView;
    private ProgressBar progressBar;
    private SwipeRefreshLayout swipeRefresh;
    private LinearLayout offlineLayout;
    private ImageView imgOfflineAnim;
    private Animation pulseAnim;
    private boolean dialogShownForCurrentOffline = false;

    private ValueCallback<Uri[]> filePathCallback;
    private NfcAdapter nfcAdapter;
    private PendingIntent nfcPendingIntent;

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    if (result.getData().getData() != null) {
                        results = new Uri[]{result.getData().getData()};
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        progressBar = findViewById(R.id.progressBar);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        offlineLayout = findViewById(R.id.offlineLayout);
        imgOfflineAnim = findViewById(R.id.imgOfflineAnim);
        Button btnRetry = findViewById(R.id.btnRetry);
        Button btnOpenSettings = findViewById(R.id.btnOpenSettings);

        pulseAnim = AnimationUtils.loadAnimation(this, R.anim.pulse_offline);

        btnRetry.setOnClickListener(v -> loadWebsiteWithNetworkCheck(true));
        btnOpenSettings.setOnClickListener(v -> openInternetSettings());

        setupNfc();
        requestAllPermissions();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                swipeRefresh.setRefreshing(false);
                if (isNetworkConnected()) {
                    hideOfflineState();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request.isForMainFrame() && !isNetworkConnected()) {
                    swipeRefresh.setRefreshing(false);
                    showOfflineState(true);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                } else {
                    progressBar.setVisibility(View.GONE);
                }
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                                                           GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;

                Intent intent = fileChooserParams.createIntent();
                try {
                    fileChooserLauncher.launch(intent);
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        swipeRefresh.setOnRefreshListener(() -> loadWebsiteWithNetworkCheck(false));
        loadWebsiteWithNetworkCheck(true);
        handleNfcIntent(getIntent());
    }

    private void loadWebsiteWithNetworkCheck(boolean showConfirmDialog) {
        if (!isNetworkConnected()) {
            swipeRefresh.setRefreshing(false);
            showOfflineState(showConfirmDialog);
            return;
        }
        hideOfflineState();
        if (webView.getUrl() == null || webView.getUrl().isEmpty()) {
            webView.loadUrl(TARGET_URL);
        } else {
            webView.reload();
        }
    }

    private boolean isNetworkConnected() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            android.net.Network network = cm.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && (
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            );
        } else {
            android.net.NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        }
    }

    private void showOfflineState(boolean showConfirmDialog) {
        offlineLayout.setVisibility(View.VISIBLE);
        imgOfflineAnim.startAnimation(pulseAnim);

        if (showConfirmDialog && !dialogShownForCurrentOffline && !isFinishing()) {
            dialogShownForCurrentOffline = true;
            new AlertDialog.Builder(this)
                    .setTitle("Koneksi Internet Terputus")
                    .setMessage("E-Presensi membutuhkan internet untuk memuat data. Sambungkan ke Wi-Fi atau data seluler sekarang?")
                    .setPositiveButton("Sambungkan", (dialog, which) -> openInternetSettings())
                    .setNegativeButton("Nanti", (dialog, which) -> dialog.dismiss())
                    .show();
        }
    }

    private void hideOfflineState() {
        dialogShownForCurrentOffline = false;
        imgOfflineAnim.clearAnimation();
        offlineLayout.setVisibility(View.GONE);
    }

    private void openInternetSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
            startActivity(intent);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void setupNfc() {
        nfcAdapter = NfcAdapter.getDefaultAdapter(this);
        if (nfcAdapter == null) return;

        Intent intent = new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? PendingIntent.FLAG_MUTABLE
                : 0;
        nfcPendingIntent = PendingIntent.getActivity(this, 0, intent, flags);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (nfcAdapter != null && nfcAdapter.isEnabled() && nfcPendingIntent != null) {
            nfcAdapter.enableForegroundDispatch(this, nfcPendingIntent, null, null);
        }
        if (offlineLayout != null && offlineLayout.getVisibility() == View.VISIBLE && isNetworkConnected()) {
            loadWebsiteWithNetworkCheck(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (nfcAdapter != null) {
            nfcAdapter.disableForegroundDispatch(this);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNfcIntent(intent);
    }

    private void handleNfcIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (NfcAdapter.ACTION_NDEF_DISCOVERED.equals(action)
                || NfcAdapter.ACTION_TAG_DISCOVERED.equals(action)
                || NfcAdapter.ACTION_TECH_DISCOVERED.equals(action)) {

            Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
            String uidHex = tag != null ? bytesToHex(tag.getId()) : "";
            String payloadText = extractNdefText(intent);
            String valueToSend = !payloadText.isEmpty() ? payloadText : uidHex;

            if (!valueToSend.isEmpty()) {
                Toast.makeText(this, "NFC terbaca: " + valueToSend, Toast.LENGTH_SHORT).show();
                sendNfcToWeb(uidHex, payloadText, valueToSend);
            }
        }
    }

    private String extractNdefText(Intent intent) {
        Parcelable[] rawMsgs = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        if (rawMsgs == null || rawMsgs.length == 0) return "";
        NdefMessage msg = (NdefMessage) rawMsgs[0];
        NdefRecord[] records = msg.getRecords();
        if (records == null || records.length == 0) return "";
        byte[] payload = records[0].getPayload();
        if (payload == null || payload.length == 0) return "";
        int langLen = payload[0] & 0x3F;
        if (payload.length <= 1 + langLen) return "";
        return new String(payload, 1 + langLen, payload.length - 1 - langLen, StandardCharsets.UTF_8).trim();
    }

    private String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }

    private void sendNfcToWeb(String uid, String text, String value) {
        String safeVal = value.replace("\\", "\\\\").replace("'", "\\'");
        String safeUid = uid.replace("\\", "\\\\").replace("'", "\\'");
        String safeText = text.replace("\\", "\\\\").replace("'", "\\'");

        String js = "(function() {" +
                "  var el = document.activeElement;" +
                "  if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA')) {" +
                "    el.value = '" + safeVal + "';" +
                "    el.dispatchEvent(new Event('input', { bubbles: true }));" +
                "    el.dispatchEvent(new Event('change', { bubbles: true }));" +
                "  }" +
                "  window.dispatchEvent(new CustomEvent('nfcTagRead', {" +
                "    detail: { uid: '" + safeUid + "', text: '" + safeText + "', value: '" + safeVal + "' }" +
                "  }));" +
                "})();";

        webView.evaluateJavascript(js, null);
    }

    private void requestAllPermissions() {
        List<String> permissions = new ArrayList<>();
        permissions.add(Manifest.permission.CAMERA);
        permissions.add(Manifest.permission.RECORD_AUDIO);
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
            permissions.add(Manifest.permission.READ_MEDIA_IMAGES);
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }

        List<String> needed = new ArrayList<>();
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }
}
