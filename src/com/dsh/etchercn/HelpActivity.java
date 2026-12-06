package com.dsh.etchercn;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class HelpActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        boolean dark = false;
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        int mode = p.getInt("theme", 0);
        if (mode == 2) dark = true;
        else if (mode == 0) {
            dark = (getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        }
        setTheme(dark ? android.R.style.Theme_DeviceDefault
                      : android.R.style.Theme_DeviceDefault_Light);
        super.onCreate(b);

        String html = readAsset("help.html");
        if (dark) {
            String override = "<style>:root{--bg:#121212;--fg:#e6e6e6;--head:#7fb2ff;"
                    + "--card:#1e1e1e;--code:#2a2a2a;--line:#7fb2ff;"
                    + "--bad:#3a1f1f;--ok:#1f2f22;--tbl:#555}</style>";
            html = html.replace("</head>", override + "</head>");
        }

        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(false);
        if (Build.VERSION.SDK_INT >= 33) {
            web.getSettings().setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= 29) {
            web.getSettings().setForceDark(WebSettings.FORCE_DARK_OFF);
        }
        web.setWebViewClient(new WebViewClient());
        web.setBackgroundColor(dark ? 0xff121212 : 0xfffafafa);
        web.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "utf-8", null);
        setContentView(web);
    }

    private String readAsset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "<html><body><h2>说明加载失败</h2><p>" + e + "</p></body></html>";
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
