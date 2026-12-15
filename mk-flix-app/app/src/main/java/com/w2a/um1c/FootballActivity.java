package com.w2a.um1c;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Football mini app (docs/mini-apps-plan.md): Blendy Sports' UI inside
 * Blendy Play, ported from the standalone Blendy Sports app's MainActivity.
 * The gate (MainActivity) opens it with MKFlixNative.openFootball; leaving it
 * (Home, Movies, a blocked play, Back at its root) finishes this activity and
 * sends MainActivity's gate where the user is going (EXTRA_GATE), so Movies'
 * WebView is never touched while Football runs.
 *
 * Two WebViews are stacked in one FrameLayout:
 *  - uiView (on top, transparent): the app's own React UI, the same build
 *    as the desktop app (sync-web.sh copies it into assets/web). It's served
 *    from https://appassets.androidplatform.net/web/ so it has a normal
 *    https origin (module scripts and fetch don't work from file://).
 *  - playerView (below): the source's match page, opened only while the
 *    player screen is up, at the position of the UI's video box. The same
 *    player.css / player-bridge.js the desktop app injects leave only the
 *    video showing, and ad/tracker hosts are blocked.
 * The UI drives the player through the BlendyAndroid JavaScript interface
 * (see src/platform.ts and src/components/PlayerSurface.tsx in
 * blendy-sports-desktop). The user only ever touches uiView: it covers the
 * whole screen, and the player page isn't focusable.
 *
 * Also here: the splash, the Back button (handed to the UI), fullscreen,
 * picture-in-picture, and recovery when either WebView's process dies.
 */
public class FootballActivity extends Activity {
    private static final String TAG = "BlendyFootball";

    /** Intent extra: the match to open (after paying from its streams). */
    static final String EXTRA_MATCH = "matchId";
    /** The UI's files, copied from the blendy-sports repo by sync-football.sh. */
    static final String ASSET_INDEX = "football/web/index.html";

    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String APP_URL = "https://" + APP_HOST + "/football/web/index.html";

    /** The source site and its mirrors: the only pages the player may load. */
    private static final Set<String> SOURCE_HOSTS = new HashSet<>(Arrays.asList(
            "www.camel1.tv", "camel1.tv", "www.camel2.live", "camel2.live", "www.camel1.to", "camel1.to"));

    /** A desktop Chrome user agent: the injected player files were written
     * against the source's desktop page. */
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";

    // Shorter than at app start: this splash covers a switch between mini apps.
    private static final long SPLASH_MIN_MS = 1500;
    private static final long SPLASH_MAX_MS = 12000;
    // UI crash recovery: reload up to this many times a minute, then show the error view.
    private static final int MAX_RELOADS = 2;
    private static final long CRASH_WINDOW_MS = 60_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private WebView uiView;
    private WebView playerView;
    private View splash;
    private ObjectAnimator[] splashAnimators;
    private long splashShownAt;
    private boolean splashGone;
    private final List<Long> uiCrashes = new ArrayList<>();

    private String playerCss = "";
    private String playerBridgeJs = "";
    private List<String> blockedHosts = new ArrayList<>();

    private boolean fullscreen;
    private boolean inPip;
    /** Where the UI's video box is, in device pixels (left, top, width, height). */
    private final int[] playerBounds = new int[4];

    // ---- Lifecycle -------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        playerCss = readAsset("football/player/player.css");
        playerBridgeJs = readAsset("football/player/player-bridge.js");
        blockedHosts = readBlockedHosts();

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        createUiView();
        showSplash();
        uiView.loadUrl(startUrl());
    }

    /** The UI, opened on a match when the gate passes one (#match=<id>). */
    private String startUrl() {
        String match = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_MATCH);
        if (match == null || !match.matches("[A-Za-z0-9_-]{1,64}")) return APP_URL;
        return APP_URL + "#match=" + match;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (uiView != null) uiView.onResume();
        if (playerView != null) playerView.onResume();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Leaving the app (not into picture-in-picture): don't keep playing
        // sound in the background.
        if (playerView != null && !inPip) {
            playerView.evaluateJavascript("window.__blendy && window.__blendy.pause()", null);
        }
    }

    @Override
    protected void onDestroy() {
        closePlayer();
        if (uiView != null) uiView.destroy();
        super.onDestroy();
    }

    // ---- The UI WebView ----------------------------------------------------------

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    private void createUiView() {
        uiView = new WebView(this);
        uiView.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = uiView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        uiView.addJavascriptInterface(new Bridge(), "BlendyAndroid");
        uiView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (APP_HOST.equals(url.getHost())) return serveAsset(url.getPath());
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // The UI never navigates away from itself.
                return !APP_HOST.equals(request.getUrl().getHost());
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                recoverUi(detail.didCrash() ? "crashed" : "killed");
                return true;
            }
        });
        uiView.setWebChromeClient(new WebChromeClient());
        root.addView(uiView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        uiView.requestFocus();
    }

    /** Serves the bundled UI (assets/web) to the UI WebView. */
    private WebResourceResponse serveAsset(String path) {
        if (path == null || !path.startsWith("/football/web/")) return notFound();
        String asset = path.substring(1);
        if (asset.endsWith("/")) asset += "index.html";
        if (asset.contains("..")) return notFound();
        try {
            InputStream in = getAssets().open(asset);
            return new WebResourceResponse(mimeType(asset), null, in);
        } catch (IOException e) {
            return notFound();
        }
    }

    private static WebResourceResponse notFound() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }

    private static String mimeType(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    /**
     * The UI's renderer died: rebuild it and load the app again. If it keeps
     * dying (more than MAX_RELOADS times a minute), show a native error view
     * with Try again instead of looping.
     */
    private void recoverUi(String reason) {
        Log.e(TAG, "UI renderer gone (" + reason + ")");
        closePlayer();
        long now = System.currentTimeMillis();
        uiCrashes.removeIf(t -> now - t > CRASH_WINDOW_MS);
        uiCrashes.add(now);
        root.removeView(uiView);
        uiView.destroy();
        uiView = null;
        if (uiCrashes.size() <= MAX_RELOADS) {
            createUiView();
            uiView.loadUrl(APP_URL);
        } else {
            showErrorView();
        }
        hideSplash(true);
    }

    private void showErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.BLACK);
        int pad = dp(24);
        box.setPadding(pad, pad, pad, pad);

        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.splash_logo);
        box.addView(mark, new LinearLayout.LayoutParams(dp(96), dp(96)));

        TextView title = new TextView(this);
        title.setText("Football stopped working");
        title.setTextColor(0xFFF2F2F5);
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(20), 0, dp(8));
        box.addView(title);

        TextView body = new TextView(this);
        body.setText("Something went wrong and Football had to stop. Try again, and if it keeps happening, restart Blendy Play.");
        body.setTextColor(0xFF9A9AA8);
        body.setTextSize(15);
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, 0, 0, dp(24));
        box.addView(body);

        Button retry = new Button(this);
        retry.setText("Try again");
        retry.setOnClickListener(v -> {
            root.removeView(box);
            uiCrashes.clear();
            createUiView();
            uiView.loadUrl(APP_URL);
        });
        box.addView(retry);

        root.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        retry.requestFocus();
    }

    // ---- The player WebView --------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private void openPlayer(String url) {
        closePlayer();
        if (!isSourceUrl(Uri.parse(url))) {
            Log.w(TAG, "Refusing to open a player page that isn't the source's: " + url);
            emitToUi("fail");
            return;
        }
        // The UI checks first; this holds whatever the UI does.
        if (!isSubscribed()) {
            Log.w(TAG, "Refusing to open the player without a subscription");
            emitToUi("fail");
            return;
        }
        playerView = new WebView(this);
        playerView.setBackgroundColor(Color.BLACK);
        // The user never touches or focuses the source's page.
        playerView.setFocusable(false);
        playerView.setFocusableInTouchMode(false);
        playerView.setVisibility(View.INVISIBLE);
        WebSettings s = playerView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(DESKTOP_UA);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        // With multiple windows on and onCreateWindow refusing, pop-ups and
        // pop-unders simply don't open.
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Wide desktop page, scaled to the box.
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);

        final WebView self = playerView;
        playerView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String host = request.getUrl().getHost();
                if (host != null && isBlockedHost(host.toLowerCase())) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !isSourceUrl(request.getUrl());
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                injectPlayerFiles(view);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // Again once loaded: the bridge is idempotent, and the CSS
                // may need re-adding if the page replaced <head>.
                injectPlayerFiles(view);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && view == playerView) emitToUi("fail");
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.e(TAG, "Player renderer gone (" + (detail.didCrash() ? "crashed" : "killed") + ")");
                if (view == playerView) {
                    root.removeView(playerView);
                    playerView = null;
                    emitToUi("gone");
                }
                view.destroy();
                return true;
            }
        });
        playerView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                return false;
            }
        });
        // Under the UI, which stays on top and takes every touch and key.
        root.addView(playerView, 0, boundsParams());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        self.loadUrl(url);
    }

    private void injectPlayerFiles(WebView view) {
        String css = JSONObject.quote(playerCss);
        view.evaluateJavascript(
                "(function(){var id='blendy-player-css';if(document.getElementById(id))return;"
                        + "var s=document.createElement('style');s.id=id;s.textContent=" + css + ";"
                        + "(document.head||document.documentElement).appendChild(s);})();", null);
        view.evaluateJavascript(playerBridgeJs, null);
    }

    private void closePlayer() {
        if (playerView == null) return;
        WebView v = playerView;
        playerView = null;
        root.removeView(v);
        v.stopLoading();
        v.loadUrl("about:blank");
        v.destroy();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (fullscreen) setFullscreen(false);
    }

    private FrameLayout.LayoutParams boundsParams() {
        if (fullscreen || inPip || playerBounds[2] <= 0 || playerBounds[3] <= 0) {
            return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(playerBounds[2], playerBounds[3]);
        lp.leftMargin = playerBounds[0];
        lp.topMargin = playerBounds[1];
        return lp;
    }

    private void applyPlayerBounds() {
        if (playerView != null) playerView.setLayoutParams(boundsParams());
    }

    private boolean isSourceUrl(Uri url) {
        return url != null && "https".equals(url.getScheme()) && url.getHost() != null
                && SOURCE_HOSTS.contains(url.getHost().toLowerCase());
    }

    private boolean isBlockedHost(String host) {
        for (String b : blockedHosts) {
            if (host.equals(b) || host.endsWith("." + b)) return true;
        }
        return false;
    }

    /** Tells the UI the player page crashed ("gone") or couldn't load ("fail"). */
    private void emitToUi(String event) {
        emitToUi(event, "null");
    }

    /** An event with data (a JSON value) for the UI: update progress and failures. */
    private void emitToUi(String event, String json) {
        main.post(() -> {
            if (uiView == null) return;
            uiView.evaluateJavascript("window.__blendyAndroid && window.__blendyAndroid.emit("
                    + JSONObject.quote(event) + ", " + JSONObject.quote(json) + ")", null);
        });
    }

    // ---- What the UI may call (window.BlendyAndroid) -------------------------------
    // Called on a WebView thread; everything touching views goes to the main thread.

    private class Bridge {
        @JavascriptInterface
        public void appReady() {
            main.post(() -> hideSplash(false));
        }

        @JavascriptInterface
        public void openPlayer(String url) {
            main.post(() -> FootballActivity.this.openPlayer(url));
        }

        @JavascriptInterface
        public void closePlayer() {
            main.post(FootballActivity.this::closePlayer);
        }

        @JavascriptInterface
        public void setPlayerVisible(boolean visible) {
            main.post(() -> {
                if (playerView != null) playerView.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
            });
        }

        @JavascriptInterface
        public void setPlayerBounds(double x, double y, double width, double height) {
            // CSS pixels → device pixels. The UI fills the screen at scale 1,
            // so a CSS pixel is one density-independent pixel.
            float d = getResources().getDisplayMetrics().density;
            main.post(() -> {
                playerBounds[0] = Math.round((float) x * d);
                playerBounds[1] = Math.round((float) y * d);
                playerBounds[2] = Math.round((float) width * d);
                playerBounds[3] = Math.round((float) height * d);
                applyPlayerBounds();
            });
        }

        @JavascriptInterface
        public void playerEval(int id, String code, boolean userGesture) {
            main.post(() -> {
                if (playerView == null) {
                    resolveInUi(id, "null");
                    return;
                }
                playerView.evaluateJavascript(code, result -> resolveInUi(id, result));
            });
        }

        @JavascriptInterface
        public void setFullscreen(boolean on) {
            main.post(() -> FootballActivity.this.setFullscreen(on));
        }

        @JavascriptInterface
        public void enterPip() {
            main.post(FootballActivity.this::enterPip);
        }

        /** The UI switches to its TV layout (overscan margins, larger type). */
        @JavascriptInterface
        public boolean isTv() {
            return FootballActivity.this.isTv();
        }

        // Blendy Play as host (the UI's HostBridge in platform.ts).

        /** The answer the gate's last check stored, as Movies uses it. */
        @JavascriptInterface
        public boolean hostIsSubscribed() {
            return isSubscribed();
        }

        @JavascriptInterface
        public void hostOpenPaywall(String matchId) {
            String id = matchId == null ? "" : matchId.replaceAll("[^A-Za-z0-9_-]", "");
            main.post(() -> toGate("paywall" + (id.isEmpty() ? "" : "&return=football:" + id)));
        }

        @JavascriptInterface
        public void hostOpenHome() {
            main.post(() -> toGate("home"));
        }

        @JavascriptInterface
        public void hostOpenMovies() {
            main.post(() -> toGate("open=movies"));
        }
    }

    /** Answers a UI request (any thread; the WebView is called on the main one). */
    private void resolveInUi(int id, String json) {
        main.post(() -> {
            if (uiView == null) return;
            uiView.evaluateJavascript("window.__blendyAndroid && window.__blendyAndroid.resolve(" + id + ", "
                    + JSONObject.quote(json == null ? "null" : json) + ")", null);
        });
    }

    // ---- Splash ------------------------------------------------------------------

    /** The logo and wordmark on black, until the UI has its first data
     * (BlendyAndroid.appReady), at least SPLASH_MIN_MS, at most SPLASH_MAX_MS.
     * Same motion as the desktop splash (electron/splash.html): the mark
     * pulses, the wordmark rises in, and a neon line sweeps under it. */
    private void showSplash() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.BLACK);
        box.setClickable(true); // swallow touches while it's up

        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.splash_logo);
        box.addView(mark, new LinearLayout.LayoutParams(dp(180), dp(180)));

        ImageView word = new ImageView(this);
        word.setImageResource(R.drawable.splash_wordmark);
        word.setAdjustViewBounds(true);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        wl.topMargin = dp(22);
        box.addView(word, wl);

        // The loading line: a faint 160x3 dp track with a neon segment
        // (40% wide) sweeping across it.
        FrameLayout track = new FrameLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(0x26FFFFFF);
        trackBg.setCornerRadius(dp(2));
        track.setBackground(trackBg);
        track.setClipChildren(true);
        View sweep = new View(this);
        GradientDrawable neon = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF2FB1BE, 0xFFB82FAA, 0xFFE0243A});
        neon.setCornerRadius(dp(2));
        sweep.setBackground(neon);
        int trackWidth = dp(160);
        int sweepWidth = Math.round(trackWidth * 0.4f);
        track.addView(sweep, new FrameLayout.LayoutParams(sweepWidth, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(trackWidth, dp(3));
        tl.topMargin = dp(24);
        box.addView(track, tl);

        // Motion. The animators stop with the views when the splash is removed.
        ObjectAnimator pulseX = ObjectAnimator.ofFloat(mark, View.SCALE_X, 1f, 0.94f);
        ObjectAnimator pulseY = ObjectAnimator.ofFloat(mark, View.SCALE_Y, 1f, 0.94f);
        ObjectAnimator pulseA = ObjectAnimator.ofFloat(mark, View.ALPHA, 1f, 0.7f);
        for (ObjectAnimator a : new ObjectAnimator[]{pulseX, pulseY, pulseA}) {
            a.setDuration(800);
            a.setStartDelay(300);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.setInterpolator(new AccelerateDecelerateInterpolator());
            a.start();
        }
        word.setAlpha(0f);
        word.setTranslationY(dp(12));
        word.animate().alpha(1f).translationY(0f).setStartDelay(250).setDuration(500).start();
        track.setAlpha(0f);
        track.animate().alpha(1f).setStartDelay(550).setDuration(400).start();
        ObjectAnimator sweepAnim = ObjectAnimator.ofFloat(sweep, View.TRANSLATION_X, -sweepWidth, trackWidth);
        sweepAnim.setDuration(1300);
        sweepAnim.setRepeatCount(ValueAnimator.INFINITE);
        sweepAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        sweepAnim.start();
        splashAnimators = new ObjectAnimator[]{pulseX, pulseY, pulseA, sweepAnim};

        splash = box;
        splashShownAt = System.currentTimeMillis();
        root.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        main.postDelayed(() -> hideSplash(true), SPLASH_MAX_MS);
    }

    private void hideSplash(boolean now) {
        if (splashGone || splash == null) return;
        long wait = now ? 0 : Math.max(0, SPLASH_MIN_MS - (System.currentTimeMillis() - splashShownAt));
        splashGone = true;
        main.postDelayed(() -> splash.animate().alpha(0f).setDuration(450).withEndAction(() -> {
            if (splashAnimators != null) for (ObjectAnimator a : splashAnimators) a.cancel();
            splashAnimators = null;
            root.removeView(splash);
            splash = null;
            if (uiView != null) uiView.requestFocus();
        }), wait);
    }

    // ---- Back --------------------------------------------------------------------

    /** Back (phone button, gesture or TV remote) goes to the UI, which closes
     * a sheet, the player or a screen. On Football's own Home it goes to
     * Blendy Play's home screen. */
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (uiView == null) {
            super.onBackPressed();
            return;
        }
        uiView.evaluateJavascript("window.__blendyBack ? window.__blendyBack() : false", handled -> {
            if (!"true".equals(handled)) toGate("home");
        });
    }

    // ---- Remote media keys -------------------------------------------------------

    /** The remote's play/pause keys go to the UI's player (the WebView doesn't
     * pass them to the page as key events). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        String action = null;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: action = "playpause"; break;
            case KeyEvent.KEYCODE_MEDIA_PLAY: action = "play"; break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: action = "pause"; break;
        }
        if (action == null || uiView == null) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            uiView.evaluateJavascript(
                    "window.__blendyMediaKey && window.__blendyMediaKey('" + action + "')", null);
        }
        return true;
    }

    // ---- Fullscreen & picture-in-picture ------------------------------------------

    @SuppressWarnings("deprecation")
    private void setFullscreen(boolean on) {
        fullscreen = on;
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                if (on) {
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    c.show(WindowInsets.Type.systemBars());
                }
            }
        } else {
            w.getDecorView().setSystemUiVisibility(on
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    : View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        // Phones turn to landscape for fullscreen; TVs already are.
        if (!isTv()) {
            setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        applyPlayerBounds();
    }

    private boolean canPip() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                && !isTv();
    }

    private void enterPip() {
        if (!canPip() || playerView == null) return;
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build());
        } catch (IllegalStateException e) {
            Log.w(TAG, "Picture-in-picture not available", e);
        }
    }

    /** Pressing Home while a match plays shrinks it into picture-in-picture. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (playerView != null && playerView.getVisibility() == View.VISIBLE) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPip, newConfig);
        inPip = isInPip;
        // In the floating window only the video shows; the UI comes back after.
        if (uiView != null) uiView.setVisibility(isInPip ? View.INVISIBLE : View.VISIBLE);
        applyPlayerBounds();
    }

    /** Same test as MainActivity's, so both mini apps agree on what a TV is. */
    private boolean isTv() {
        android.app.UiModeManager uiMode = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        return uiMode != null && uiMode.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    // ---- Leaving Football ----------------------------------------------------------

    /** MainActivity's cached subscription answer (its Subscription class). */
    private boolean isSubscribed() {
        SharedPreferences p = getSharedPreferences("mkflix", MODE_PRIVATE);
        return p.getBoolean("active", false);
    }

    /** Back to MainActivity, whose gate opens at `hash` (its entry modes). */
    private void toGate(String hash) {
        closePlayer();
        Intent i = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_GATE, hash)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    // ---- Helpers -----------------------------------------------------------------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (IOException e) {
            Log.e(TAG, "Missing asset " + name + " (run sync-football.sh)", e);
            return "";
        }
    }

    private List<String> readBlockedHosts() {
        List<String> hosts = new ArrayList<>();
        for (String line : readAsset("football/player/blocked-hosts.txt").split("\n")) {
            String h = line.trim().toLowerCase();
            if (!h.isEmpty() && !h.startsWith("#")) hosts.add(h);
        }
        return hosts;
    }
}
