package ai.personalai.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Personal AI — Android shell.
 *
 * Loads the Personal AI web app (FastAPI + OpenJarvis) in a WebView.
 * The server can be the same machine on LAN, an emulator host, or any
 * public deployment; it is configured on first launch and changeable
 * from the ⚙ button.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "personal_ai";
    private static final String KEY_URL = "server_url";
    private static final String DEFAULT_URL = "http://10.0.2.2:8000";
    private static final int REQ_MIC = 41;

    private WebView web;
    private SharedPreferences prefs;
    private PermissionRequest pendingAudio;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0D1117);

        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        Button gear = new Button(this);
        gear.setText("⚙");
        gear.setTextSize(16);
        gear.setTextColor(0xFFFFFFFF);
        gear.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        gp.topMargin = dp(12);
        gp.rightMargin = dp(12);
        gp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        gear.setLayoutParams(gp);
        gear.setPadding(dp(14), dp(6), dp(14), dp(6));
        gear.setOnClickListener(v -> showSettingsDialog(false));
        root.addView(gear);

        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean audio = false;
                    for (String res : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                            audio = true;
                        }
                    }
                    if (!audio) {
                        request.deny();
                        return;
                    }
                    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED) {
                        request.grant(request.getResources());
                    } else {
                        pendingAudio = request;
                        requestPermissions(
                                new String[]{android.Manifest.permission.RECORD_AUDIO},
                                REQ_MIC);
                    }
                });
            }
        });

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            String saved = prefs.getString(KEY_URL, "");
            if (saved.isEmpty()) {
                showSettingsDialog(true);
            } else {
                web.loadUrl(saved);
            }
        }
    }

    private void showSettingsDialog(final boolean firstRun) {
        final EditText input = new EditText(this);
        input.setText(prefs.getString(KEY_URL, DEFAULT_URL));
        input.setHint("http://192.168.1.5:8000");
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);

        FrameLayout box = new FrameLayout(this);
        int pad = dp(20);
        box.setPadding(pad, 0, pad, 0);
        box.addView(input);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(firstRun ? "Connect to your server" : "Server settings")
                .setMessage("Address of Personal AI running on your computer.\n\n"
                        + "• Emulator: " + DEFAULT_URL + "\n"
                        + "• Phone: http://YOUR-PC-LAN-IP:8000\n"
                        + "• Public: https://your-deployment")
                .setView(box)
                .setPositiveButton(getString(R.string.connect), (d, w) -> {
                    String url = input.getText().toString().trim();
                    if (url.isEmpty()) {
                        Toast.makeText(this, "URL required", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.edit().putString(KEY_URL, url).apply();
                    web.loadUrl(url);
                });

        if (firstRun) {
            b.setNegativeButton(getString(R.string.cancel), (d, w) -> finish());
        } else {
            b.setNeutralButton("Reload", (d, w) -> web.reload());
        }
        b.show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_MIC && pendingAudio != null) {
            if (results.length > 0
                    && results[0] == PackageManager.PERMISSION_GRANTED) {
                pendingAudio.grant(pendingAudio.getResources());
            } else {
                pendingAudio.deny();
                Toast.makeText(this,
                        "Microphone permission needed for Voice mode",
                        Toast.LENGTH_LONG).show();
            }
            pendingAudio = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) {
            web.saveState(outState);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
