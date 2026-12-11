package io.github.whudsontosh.ava;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.androidbrowserhelper.trusted.LauncherActivity;

/**
 * Ava's Android app is a Trusted Web Activity: it shows the phone app that Ava serves from your PC, full screen, with
 * Chrome's engine. Everyone's PC has its own address, so the first time it asks for the pairing code from
 * Ava → Settings → Phone and remembers the address. After that it opens straight to your PC.
 */
public class MainActivity extends Activity {
    static final String PREFS = "ava";
    static final String KEY_ORIGIN = "origin";
    static final String ACTION_REPAIR = "io.github.whudsontosh.ava.REPAIR";

    private TextView error;
    private EditText link;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean repair = ACTION_REPAIR.equals(getIntent().getAction());
        String origin = prefs().getString(KEY_ORIGIN, null);
        if (origin != null && !repair) {
            open(Uri.parse(origin + "/"));
            return;
        }
        showSetup(origin);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (ACTION_REPAIR.equals(intent.getAction())) showSetup(prefs().getString(KEY_ORIGIN, null));
    }

    private SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }

    /** Show the web app at this address and step out of the way. */
    private void open(Uri uri) {
        Intent i = new Intent(this, LauncherActivity.class);
        i.setData(uri);
        startActivity(i);
        finish();
    }

    /**
     * A pairing link looks like https://your-pc.example/#pair=CODE (it's what the QR code in Ava → Settings → Phone
     * holds). Returns the address part (https://host[:port]) or null if it isn't one.
     */
    static String originOf(String text) {
        if (text == null) return null;
        String t = text.trim();
        int sp = t.indexOf("https://");
        if (sp < 0) return null;
        t = t.substring(sp).split("\\s")[0];
        Uri u = Uri.parse(t);
        if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getHost().isEmpty()) return null;
        String host = u.getHost().toLowerCase();
        if (!host.contains(".")) return null;
        return "https://" + host + (u.getPort() > 0 && u.getPort() != 443 ? ":" + u.getPort() : "");
    }

    private void pairWith(String text) {
        String origin = originOf(text);
        if (origin == null) {
            error.setText(R.string.not_a_link);
            error.setVisibility(View.VISIBLE);
            return;
        }
        prefs().edit().putString(KEY_ORIGIN, origin).apply();
        // Open the full link: its #pair=… part pairs this phone with the PC.
        open(Uri.parse(text.trim().substring(text.trim().indexOf("https://")).split("\\s")[0]));
    }

    private void scan() {
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(this, options);
        scanner.startScan()
                .addOnSuccessListener(code -> pairWith(code.getRawValue()))
                .addOnFailureListener(e -> {
                    error.setText(getString(R.string.scan_failed));
                    error.setVisibility(View.VISIBLE);
                });
    }

    // ---- the setup screen (built in code: it's small, and keeps the app to one file) ----------------------------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(String s, int sizeSp, int color, boolean mono) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (mono) { t.setTypeface(Typeface.MONOSPACE); t.setLetterSpacing(0.14f); }
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private Button button(int label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(true);
        b.setTypeface(Typeface.MONOSPACE);
        b.setLetterSpacing(0.12f);
        b.setTextColor(primary ? 0xFF04201F : 0xFF8FC9C2);
        b.setBackgroundResource(primary ? R.drawable.btn_primary : R.drawable.btn_ghost);
        b.setMinHeight(dp(52));
        return b;
    }

    private void showSetup(String current) {
        int ink = 0xFFBFEDE6, dim = 0xFF6FA9A2, accent = 0xFF5FD3E0;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(56), dp(28), dp(28));
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = text(getString(R.string.app_name).toUpperCase(), 30, accent, true);
        title.setGravity(Gravity.CENTER);
        col.addView(title);
        TextView sub = text(getString(R.string.setup_title), 13, dim, true);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(28));
        col.addView(sub);

        TextView how = text(getString(R.string.setup_how), 16, ink, false);
        how.setPadding(0, 0, 0, dp(22));
        col.addView(how);

        Button scan = button(R.string.scan, true);
        scan.setOnClickListener(v -> scan());
        col.addView(scan, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView or = text(getString(R.string.or_paste), 13, dim, false);
        or.setPadding(0, dp(26), 0, dp(8));
        col.addView(or);
        link = new EditText(this);
        link.setHint("https://…/#pair=…");
        link.setHintTextColor(dim);
        link.setTextColor(ink);
        link.setSingleLine(true);
        link.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        link.setBackgroundResource(R.drawable.field);
        link.setPadding(dp(12), dp(12), dp(12), dp(12));
        col.addView(link, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Button go = button(R.string.connect, false);
        go.setOnClickListener(v -> pairWith(link.getText().toString()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        col.addView(go, lp);

        error = text("", 14, 0xFFFF7A7A, false);
        error.setPadding(0, dp(14), 0, 0);
        error.setVisibility(View.GONE);
        col.addView(error);

        if (current != null) {
            TextView cur = text(getString(R.string.current, current.replace("https://", "")), 13, dim, false);
            cur.setPadding(0, dp(30), 0, dp(8));
            col.addView(cur);
            Button back = button(R.string.keep_current, false);
            back.setOnClickListener(v -> open(Uri.parse(current + "/")));
            col.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0xFF061113);
        sv.addView(col);
        setContentView(sv);
    }
}
