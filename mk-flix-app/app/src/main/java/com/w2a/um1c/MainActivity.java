package com.w2a.um1c;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AppOpsManager;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.os.Process;
import android.util.Rational;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.app.UiModeManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebBackForwardList;
import android.webkit.WebResourceError;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private static final String HOME_URL = "https://cinejoy.pk/";
    // Shown instead of a failed page; see showErrorPage().
    private static final String ERROR_PAGE = "file:///android_asset/error.html";
    // The account gate, loaded at startup. It checks the MK-Flix backend for an
    // active subscription and sends the WebView to HOME_URL itself once the user
    // is signed in and subscribed; otherwise it handles sign-in and payment.
    private static final String ACCOUNT_PAGE = "file:///android_asset/mkflix-account.html";
    /** Intent extra from FootballActivity: where the gate opens (#home,
     * #open=movies, #paywall&return=football:<id>). */
    static final String EXTRA_GATE = "gate";

    // Page currently being opened, to tell a page's own SSL failure from a
    // failing image or ad on it (onReceivedSslError doesn't say which).
    private String loadingUrl;
    // Page whose SSL failure is already on screen, so the follow-up generic
    // error for the same page doesn't replace the more specific message.
    private String sslFailedUrl;
    // Page the error screen is showing a failure for; Back skips over it.
    private String errorPageFailedUrl;

    private WebView webView;
    private FrameLayout fullscreenContainer;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    // Kept here because WebView.getWebChromeClient() only exists from API 26.
    private WebChromeClient chromeClient;
    // Orientation to return to when fullscreen video ends.
    private int orientationBeforeFullscreen = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    // Download waiting on the storage permission (Android 7–9 only).
    private DownloadManager.Request pendingDownload;
    private final Set<String> adHosts = new HashSet<>();
    // MK-Flix branding on cinejoy.pk, shared with the desktop app:
    // - logoJs adds assets/mkflix-logo.css, which draws the MK-Flix icon in
    //   place of the site's header logo. It runs as soon as a page is about to
    //   become visible, so the old logo doesn't show first.
    // - footerJs (assets/mkflix-footer.js) replaces the site's footer once
    //   the page has loaded.
    private String logoJs = "";
    private String footerJs = "";
    // Playback gate on cinejoy.pk (assets/mkflix-enforcer.js): blocks /watch/
    // pages while there is no active subscription and opens the paywall. It
    // reads the subscription through the MKFlixNative bridge below.
    private String enforcerJs = "";
    // "My Subscription" item added to cinejoy.pk's settings menu (assets/mkflix-menu.js).
    private String menuJs = "";
    // Golden padlock on each poster while unsubscribed (assets/mkflix-lock.js).
    private String lockJs = "";
    // Closes CineJoy's "all issues fixed, no ads, 4K" announcement popup
    // (assets/mkflix-notice.js).
    private String noticeJs = "";
    // "Still watching?" after 90 idle minutes of autoplay, and the card at the
    // end of a film (assets/mkflix-player.js).
    private String playerJs = "";
    // mkflix-cinejoy.js: one sign-in for Blendy Play and CineJoy (see the
    // CineJoy account section).
    private String cinejoyJs = "";
    // Picture-in-picture on phones (assets/mkflix-pip.js; see the
    // "Picture-in-picture" section). Empty where the phone can't do it, and
    // on a TV.
    private String pipJs = "";
    // What mkflix-pip.js last reported: a video playing on a /watch/ page,
    // and its size for the floating window's shape.
    private boolean pipPlaying;
    private int pipVideoWidth = 16;
    private int pipVideoHeight = 9;
    // Where the picture is on the page, in CSS pixels (x, y, width, height):
    // Android's hint for zooming it into the floating window. Empty when unknown.
    private final int[] pipPictureCss = new int[4];
    private android.content.BroadcastReceiver pipReceiver;
    private static final String ACTION_PIP_CONTROL = "com.mainakimani.blendyplay.PIP_CONTROL";
    private final Subscription subscription = new Subscription();

    // In-app updates (see AppUpdater). pageUrl lets the bridge serve update
    // calls to the account gate only, never to a page on cinejoy.pk.
    private AppUpdater updater;
    private volatile String pageUrl = "";
    private android.content.BroadcastReceiver installReceiver;
    // Backend URL the gate uses, from assets/mkflix-config.json (apiBase). Set
    // by the operator without editing the gate; handed over via getApiBase().
    private String apiBaseConfig = "";

    // Android TV / Google TV. The same APK runs on phones and TVs; on a TV
    // the app adds remote-control support (assets/mkflix-tv.js: desktop
    // layout, arrow-key navigation, video keys) and a pointer mode for
    // anything the arrows can't reach. Phones are unaffected.
    private boolean isTv;
    private String tvJs = "";
    private TvPointer pointer;

    // Keeping the screen on (updateKeepScreenOn): while mkflix-player.js says
    // a film is playing, on any device, and on a TV for as long as a video
    // page is open.
    private boolean filmPlaying;
    private boolean tvWatching;
    // Banner that teaches pointer mode and confirms it turning on and off.
    private TvHint hint;

    private static final int REQUEST_STORAGE_PERMISSION = 1;

    // Splash: shown when the app is opened (not when Android restores it
    // after a rotation or a trip to the background), and again whenever the
    // gate hands over to the site. It stays up through the account check and
    // the site's loading, until the site has drawn its content. See
    // showSplash().
    private FrameLayout splash;
    private long splashShownAt;
    private long splashMinMs;
    private ObjectAnimator splashPulse;
    private boolean watchingForContent;
    private final Runnable splashTimeout = this::onSplashTimeout;
    // Set when the WebView renderer process died (usually out of memory on a
    // low-RAM device loading a heavy page). Static so it survives the
    // recreate() that rebuilds the activity, where onCreate reads it to show
    // the error screen instead of reloading the page that crashed.
    private static boolean renderCrashRecovery;
    // Page that was open when the renderer died, reloaded by onCreate.
    private static String renderCrashUrl;
    // A failed page is retried this many times behind the splash before the
    // error screen shows. Old TVs and low-memory phones often load a page on
    // the second try (the crashed renderer's memory is back, a stalled
    // connection is reopened). Each Retry tap on the error screen gets the
    // same number again.
    private static final int SILENT_RETRIES = 2;
    // Wait before silent retry 1 and 2, so memory and the network can recover.
    private static final long[] SILENT_RETRY_DELAY_MS = {1000, 3000};
    // Page being retried silently and how many retries it has had. Static so
    // the count survives the recreate() after a renderer crash; otherwise a
    // page that always crashes the renderer would retry forever.
    private static String silentRetryUrl;
    private static int silentRetryCount;
    // When the page being retried last drew its content (uptime ms), or 0.
    // Its count starts afresh only once it has stayed up SILENT_RETRY_OK_MS,
    // so a page that draws from cache and then fails again straight away
    // can't keep the retries going forever.
    private static long silentRetryWorkedAt;
    private static final long SILENT_RETRY_OK_MS = 10000;
    // The silent retry waiting to run, so it can be called off.
    private Runnable pendingSilentRetry;
    // Network errors worth retrying: a stalled or dropped connection, a
    // flaky DNS lookup. Not offline (the error screen retries by itself on
    // reconnect) and not certificate errors (a firewall won't change its mind).
    private static final java.util.regex.Pattern TRANSIENT_NET_ERROR = java.util.regex.Pattern.compile(
            "TIMED_OUT|CONNECTION_(RESET|CLOSED|ABORTED|FAILED|REFUSED)|EMPTY_RESPONSE"
                    + "|NETWORK_CHANGED|NAME_NOT_RESOLVED|HTTP2_|QUIC_");
    // At startup it's shown at least this long, so it reads as an intro
    // rather than a flicker. The hand-off splash has no minimum.
    private static final long SPLASH_MIN_MS = 3000;
    // Taken down after this long even if the page is still loading, so a
    // slow network shows the site's own progress instead of a stuck splash.
    private static final long SPLASH_MAX_MS = 15000;
    // 'site' once the site has drawn its content: a section heading or a
    // video, and an image loaded on screen. Until then it shows only its
    // dark green background (false). 'other' for any page that isn't the
    // site, which has nothing to wait for. The WebView's own network error
    // page (chrome-error:) is false: it stands in for a failed page that is
    // about to be retried or replaced.
    private static final String CONTENT_READY_JS = "(function(){"
            + "if(location.protocol==='chrome-error:')return false;"
            + "if(!/(^|\\.)cinejoy\\.pk$/.test(location.hostname))return 'other';"
            + "function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0"
            + "&&r.top<innerHeight&&r.bottom>0&&getComputedStyle(e).visibility!=='hidden';}"
            + "var text=[].some.call(document.querySelectorAll('h1,h2,video'),vis);"
            + "var img=[].some.call(document.images,function(i){return i.complete&&i.naturalWidth>0&&vis(i);});"
            + "return text&&img?'site':false;})()";
    // True when a cinejoy.pk page looks blank: its body has almost no text and
    // no loaded image. A device too low on memory, or with a browser too old
    // for the site, can load the HTML but fail to render it, leaving a white
    // page; the splash timeout uses this to show the error screen instead of
    // revealing the white page. A slow-but-working site shows its own loading
    // text, so it reads as non-blank.
    private static final String PAGE_BLANK_JS = "(function(){"
            + "if(!/(^|\\.)cinejoy\\.pk$/.test(location.hostname))return false;"
            + "var t=((document.body&&document.body.innerText)||'').trim().length;"
            + "var img=[].some.call(document.images,function(i){return i.complete&&i.naturalWidth>0;});"
            + "return t<20&&!img;})()";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webview);
        // The WebView paints white until a page draws, whatever the layout's
        // background says; that was the white flash at startup.
        webView.setBackgroundColor(Color.BLACK);
        if (savedInstanceState == null) {
            showSplash(SPLASH_MIN_MS);
        }
        loadAdBlockList();
        footerJs = readAsset("mkflix-footer.js");
        enforcerJs = readAsset("mkflix-enforcer.js");
        menuJs = readAsset("mkflix-menu.js");
        lockJs = readAsset("mkflix-lock.js");
        noticeJs = readAsset("mkflix-notice.js");
        playerJs = readAsset("mkflix-player.js");
        cinejoyJs = readAsset("mkflix-cinejoy.js");
        apiBaseConfig = readConfigValue("apiBase");
        updater = new AppUpdater(this, readConfigValue("updateUrl"));
        installReceiver = AppUpdater.installStatusReceiver(this, message -> sendUpdateResult(false, null, message));
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installReceiver, AppUpdater.installStatusFilter(), Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, AppUpdater.installStatusFilter());
        }
        subscription.load();
        // The gate and the enforcer talk to the app through this. It is exposed
        // to cinejoy.pk too, but exposes nothing that lets a page there grant
        // itself a subscription: the app checks the backend for that.
        webView.addJavascriptInterface(new MkFlixBridge(), "MKFlixNative");
        String logoCss = readAsset("mkflix-logo.css");
        if (!logoCss.isEmpty()) {
            // JSONObject.quote turns the CSS into a safe JavaScript string literal.
            logoJs = "(function(){if(document.getElementById('mkflix-logo-style'))return;"
                    + "var s=document.createElement('style');s.id='mkflix-logo-style';"
                    + "s.textContent=" + JSONObject.quote(logoCss) + ";"
                    + "(document.head||document.documentElement).appendChild(s);})()";
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        // The account gate (mkflix-account.html) is a local asset that calls the
        // MK-Flix backend with fetch(). Allowing cross-origin requests from the
        // file:// origin keeps that from being blocked by CORS. It affects only
        // our own trusted asset page; once the gate hands off to cinejoy.pk the
        // origin is https and this no longer applies.
        settings.setAllowUniversalAccessFromFileURLs(true);

        UiModeManager uiMode = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        isTv = uiMode != null && uiMode.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        if (isTv) {
            tvJs = readAsset("mkflix-tv.js");
            // mkflix-tv.js asks for a 1280px-wide page; these let the WebView
            // honour that and scale it to fill the screen.
            settings.setUseWideViewPort(true);
            settings.setLoadWithOverviewMode(true);
            pointer = new TvPointer(this);
            ((ViewGroup) webView.getParent()).addView(pointer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            hint = new TvHint(this);
            ((ViewGroup) webView.getParent()).addView(hint, hint.layoutParams());
            webView.setFocusable(true);
            webView.requestFocus();
        }
        if (pipSupported()) {
            pipJs = readAsset("mkflix-pip.js");
            registerPipReceiver();
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl().toString(),
                        request.isForMainFrame(), request.hasGesture());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                // Only called before Android 7 (API 24), below our minSdk.
                return handleUrl(url, true, false);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (isAdHost(request.getUrl().toString())) {
                    return emptyResponse();
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            @SuppressWarnings("deprecation")
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                if (isAdHost(url)) {
                    return emptyResponse();
                }
                return super.shouldInterceptRequest(view, url);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                pageUrl = url == null ? "" : url;
                if (isWebUrl(url)) {
                    loadingUrl = url;
                }
                // A new page: nothing plays until its mkflix-player.js and
                // mkflix-pip.js say so.
                if (filmPlaying) {
                    filmPlaying = false;
                    updateKeepScreenOn();
                }
                setPipState(false, pipVideoWidth, pipVideoHeight);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (isWebUrl(url)) {
                    sslFailedUrl = null; // this page made it, so any earlier SSL failure is stale
                }
                // Earliest point the new page can take a script, before it is drawn.
                if (!logoJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(logoJs, null);
                }
                if (!tvJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(tvJs, null);
                }
                if (!noticeJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(noticeJs, null);
                }
                if (!enforcerJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(enforcerJs, null);
                }
                if (!menuJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(menuJs, null);
                }
                if (!lockJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(lockJs, null);
                }
                if (!cinejoyJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(cinejoyJs, null);
                }
                // Early, so the player finds the picture-in-picture API in
                // place when it builds its buttons.
                if (!pipJs.isEmpty() && isCineJoyUrl(url)) {
                    view.evaluateJavascript(pipJs, null);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                // Also called for the site's in-page navigation (history.pushState).
                boolean watching = isWatchUrl(url);
                if (!watching) {
                    setPipState(false, pipVideoWidth, pipVideoHeight);
                }
                // Playback gate: a /watch/ page reached without an active
                // subscription is sent to the paywall. The enforcer script
                // normally catches this first; this backs it up for full page
                // loads and anything it misses.
                if (watching && !subscription.isActive()) {
                    openPaywall();
                    return;
                }
                // On a TV, keep the screen on while on a video page, so the
                // screensaver doesn't start mid-film.
                tvWatching = isTv && watching;
                if (!watching) {
                    filmPlaying = false;
                }
                updateKeepScreenOn();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                String url = request.getUrl().toString();
                String desc = String.valueOf(error.getDescription());
                // Only whole-page failures, not a broken image or ad. ERR_ABORTED
                // isn't a failure (a redirect, or the user moved on). An SSL
                // failure already showed its own, more specific error screen.
                if (!request.isForMainFrame() || !isWebUrl(url)
                        || desc.contains("ERR_ABORTED") || sameUrl(url, sslFailedUrl)) {
                    return;
                }
                // A passing network fault on a cinejoy.pk page: reload it
                // behind the splash first. The splash covers the WebView's
                // own error page, and stays until the site draws its content.
                if (isCineJoyUrl(url) && TRANSIENT_NET_ERROR.matcher(desc).find()) {
                    long delay = takeSilentRetry(url);
                    if (delay >= 0) {
                        retrySilently(url, delay);
                        return;
                    }
                }
                showErrorPage(url, error.getErrorCode(), desc);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // Never load a page with a bad certificate (the default too).
                handler.cancel();
                // This callback doesn't say which frame failed. Treat it as a
                // page failure only when it's the page being opened, so one
                // blocked image or ad can't replace a working page. Networks
                // that intercept HTTPS (e.g. office firewalls) land here.
                if (sameUrl(error.getUrl(), loadingUrl)) {
                    sslFailedUrl = error.getUrl();
                    showErrorPage(error.getUrl(), -200, sslErrorName(error.getPrimaryError()));
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // The renderer process died — almost always out of memory on a
                // low-RAM device loading a heavy page, occasionally a crash. A
                // dead renderer's WebView can't be reused, and returning false
                // would let the framework kill the whole app. Drop the dead
                // WebView and rebuild the activity; onCreate then shows the
                // error screen (renderCrashRecovery) instead of a white page.
                renderCrashRecovery = true;
                renderCrashUrl = pageUrl;
                // This screen is about to be rebuilt: its pending splash
                // timeout would otherwise fire on it after the WebView is gone.
                view.removeCallbacks(splashTimeout);
                try {
                    ViewGroup parent = (ViewGroup) view.getParent();
                    if (parent != null) {
                        parent.removeView(view);
                    }
                    view.destroy();
                } catch (Exception ignored) {
                }
                if (webView == view) {
                    webView = null;
                }
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        recreate();
                    }
                });
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // The gate opened to switch mini apps (gateUrl): forget the
                // site behind it, so Back on the home screen leaves the app.
                if (clearHistoryOnGate && url != null && url.startsWith(ACCOUNT_PAGE)) {
                    clearHistoryOnGate = false;
                    view.clearHistory();
                }
                // Hand over from the splash. The gate takes it down itself when
                // it shows a screen (hideSplash), and keeps it while it checks
                // the account and hands over to the site. The site keeps it
                // until its content is drawn. Not for a page that failed, which
                // is about to be replaced by the error screen.
                if (url != null && url.startsWith(ACCOUNT_PAGE)) {
                    // The gate decides.
                } else if (isCineJoyUrl(url)) {
                    dismissSplashWhenContentShows();
                } else if (isErrorPage(url) || !sameUrl(url, errorPageFailedUrl)) {
                    dismissSplash();
                }
                try {
                    view.evaluateJavascript(adCleanupJs(), null);
                    if (isCineJoyUrl(url)) {
                        // Logo again in case commit-visible was skipped; it
                        // checks its own id, so running twice is harmless.
                        if (!logoJs.isEmpty()) {
                            view.evaluateJavascript(logoJs, null);
                        }
                        if (!footerJs.isEmpty()) {
                            view.evaluateJavascript(footerJs, null);
                        }
                        // TV script again in case commit-visible was skipped;
                        // it guards against running twice.
                        if (!tvJs.isEmpty()) {
                            view.evaluateJavascript(tvJs, null);
                        }
                        // Playback gate again in case commit-visible was
                        // skipped; it guards against running twice.
                        if (!enforcerJs.isEmpty()) {
                            view.evaluateJavascript(enforcerJs, null);
                        }
                        if (!menuJs.isEmpty()) {
                            view.evaluateJavascript(menuJs, null);
                        }
                        if (!lockJs.isEmpty()) {
                            view.evaluateJavascript(lockJs, null);
                        }
                        if (!noticeJs.isEmpty()) {
                            view.evaluateJavascript(noticeJs, null);
                        }
                        if (!playerJs.isEmpty()) {
                            view.evaluateJavascript(playerJs, null);
                        }
                        // Again in case commit-visible was skipped; it guards
                        // against running twice.
                        if (!pipJs.isEmpty()) {
                            view.evaluateJavascript(pipJs, null);
                        }
                        // Again in case commit-visible was skipped; it guards
                        // against running twice.
                        if (!cinejoyJs.isEmpty()) {
                            view.evaluateJavascript(cinejoyJs, null);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        });

        chromeClient = new WebChromeClient() {
            /**
             * What a video shows before its first frame. The WebView's own is
             * a grey play icon, which looked broken while a film loaded; a
             * black picture matches the player around it.
             */
            @Override
            public Bitmap getDefaultVideoPoster() {
                Bitmap poster = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                poster.eraseColor(Color.BLACK);
                return poster;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;

                fullscreenContainer = new FrameLayout(MainActivity.this);
                fullscreenContainer.setBackgroundColor(0xFF000000);
                fullscreenContainer.addView(view,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));

                FrameLayout decor = (FrameLayout) getWindow().getDecorView();
                decor.addView(fullscreenContainer,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));

                webView.setVisibility(View.GONE);
                hideSystemUi();
                orientationBeforeFullscreen = getRequestedOrientation();
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) {
                    return;
                }
                FrameLayout decor = (FrameLayout) getWindow().getDecorView();
                decor.removeView(fullscreenContainer);
                fullscreenContainer = null;
                customView = null;
                if (customViewCallback != null) {
                    customViewCallback.onCustomViewHidden();
                }
                webView.setVisibility(View.VISIBLE);
                showSystemUi();
                setRequestedOrientation(orientationBeforeFullscreen);
            }
        };
        webView.setWebChromeClient(chromeClient);

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent,
                                        String contentDisposition, String mimeType,
                                        long contentLength) {
                try {
                    String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.setMimeType(mimeType);
                    request.addRequestHeader("User-Agent", userAgent);
                    // DownloadManager doesn't share the WebView's cookie jar, so
                    // pass the session cookies along or logged-in downloads fail.
                    String cookies = CookieManager.getInstance().getCookie(url);
                    if (cookies != null) {
                        request.addRequestHeader("Cookie", cookies);
                    }
                    request.setTitle(fileName);
                    request.setDescription("Downloading file");
                    request.allowScanningByMediaScanner();
                    request.setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(
                            Environment.DIRECTORY_DOWNLOADS, fileName);

                    if (needsStoragePermission()) {
                        pendingDownload = request;
                        requestPermissions(
                                new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                                REQUEST_STORAGE_PERMISSION);
                    } else {
                        enqueueDownload(request);
                    }
                } catch (Exception e) {
                    Toast.makeText(getApplicationContext(),
                            "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });

        if (renderCrashRecovery) {
            // Rebuilt after a renderer crash. Don't restore the WebView state
            // (that would reopen the page mid-crash); load the page afresh
            // behind the splash, up to SILENT_RETRIES times, then show the
            // error screen with a device-specific message.
            renderCrashRecovery = false;
            String crashed = renderCrashUrl;
            renderCrashUrl = null;
            String target = isCineJoyUrl(crashed)
                    || (crashed != null && crashed.startsWith(ACCOUNT_PAGE)) ? crashed : HOME_URL;
            long delay = takeSilentRetry(target);
            if (delay >= 0) {
                retrySilently(target, delay);
            } else {
                showErrorPage(target, 0, "BLENDY_RENDERER_GONE");
            }
        } else if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(gateUrl(getIntent() == null ? null : getIntent().getStringExtra(EXTRA_GATE)));
        }
    }

    /** Football finished and sends the gate somewhere (FootballActivity.toGate). */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String hash = intent == null ? null : intent.getStringExtra(EXTRA_GATE);
        if (hash != null && webView != null) webView.loadUrl(gateUrl(hash));
    }

    /**
     * The gate, opened at `hash`. The page under Football is usually the gate
     * already, and a load that differs only after '#' wouldn't reload it, so
     * the gate wouldn't run: a fresh query makes it a full load.
     */
    private String gateUrl(String hash) {
        if (hash == null || hash.isEmpty()) return ACCOUNT_PAGE;
        clearHistoryOnGate = true;
        return ACCOUNT_PAGE + "?at=" + System.currentTimeMillis() + "#" + hash;
    }

    /** Set by gateUrl: the next gate load starts a fresh history. */
    private volatile boolean clearHistoryOnGate;

    /** The home screen's Football choice (only from the gate). */
    private void openFootball(String matchId) {
        Intent i = new Intent(this, FootballActivity.class);
        if (matchId != null && !matchId.isEmpty()) i.putExtra(FootballActivity.EXTRA_MATCH, matchId);
        startActivity(i);
    }

    /** Whether this build carries the Football UI (sync-football.sh was run). */
    private boolean hasFootball() {
        try (InputStream in = getAssets().open(FootballActivity.ASSET_INDEX)) {
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /**
     * Splash: the Blendy Play mark, gently pulsing, with the wordmark and a
     * loading bar under it, until the site has drawn its content.
     *
     * At startup the window background (res/drawable/splash_window.xml)
     * already shows the mark from the moment the app opens, while the WebView
     * starts up, and on Android 12+ the system splash shows the icon in the
     * same spot. This view takes over from them without the mark moving, then
     * fades out to reveal the page. When the gate hands over to the site
     * later, it fades in over the gate instead.
     *
     * @param minMs how long it stays up at least: SPLASH_MIN_MS at startup,
     *              0 for the hand-off
     */
    private void showSplash(long minMs) {
        if (splash != null) {
            return; // already up: the startup splash carries on
        }
        boolean handOff = minMs == 0;
        float dp = getResources().getDisplayMetrics().density;
        splash = new FrameLayout(this);
        splash.setBackgroundColor(Color.BLACK);
        // Swallows touches meant for the page underneath while it shows.
        splash.setClickable(true);

        FrameLayout group = new FrameLayout(this);
        splash.addView(group, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.splash_logo);
        int logoSize = Math.round(240 * dp);
        group.addView(logo, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));

        LinearLayout below = new LinearLayout(this);
        below.setOrientation(LinearLayout.VERTICAL);
        below.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView word = new ImageView(this);
        word.setImageResource(R.drawable.splash_wordmark);
        word.setAlpha(0f);
        word.setTranslationY(12 * dp);
        below.addView(word, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(32 * dp)));
        LoadingBar bar = new LoadingBar(this);
        bar.setAlpha(0f);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                Math.round(140 * dp), Math.round(3 * dp));
        barParams.topMargin = Math.round(18 * dp);
        below.addView(bar, barParams);
        // Placed under the mark once the size is known (splashAligner).
        group.addView(below, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP));

        ((ViewGroup) webView.getParent()).addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        splash.getViewTreeObserver().addOnPreDrawListener(splashAligner);
        if (handOff) {
            splash.setAlpha(0f);
            splash.animate().alpha(1f).setDuration(200);
        }

        word.animate().alpha(1f).translationY(0f)
                .setStartDelay(250).setDuration(500)
                .setInterpolator(new AccelerateDecelerateInterpolator());
        bar.animate().alpha(1f).setStartDelay(550).setDuration(400);
        // Same pulse as the site's loading screen (mkflix-pulse in
        // mkflix-logo.css), so the two read as one.
        splashPulse = ObjectAnimator.ofPropertyValuesHolder(logo,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 0.94f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.94f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.7f));
        splashPulse.setDuration(800);
        splashPulse.setStartDelay(300);
        splashPulse.setRepeatCount(ValueAnimator.INFINITE);
        splashPulse.setRepeatMode(ValueAnimator.REVERSE);
        splashPulse.setInterpolator(new AccelerateDecelerateInterpolator());
        splashPulse.start();

        splashShownAt = SystemClock.uptimeMillis();
        splashMinMs = minMs;
        webView.postDelayed(splashTimeout, SPLASH_MAX_MS);
    }

    /**
     * Take the splash down once the site has drawn its content
     * (CONTENT_READY_JS), checking every 250 ms. SPLASH_MAX_MS still applies,
     * and the gate's hideSplash ends it too if the site sends the user there.
     */
    private void dismissSplashWhenContentShows() {
        if (splash == null || watchingForContent) {
            return;
        }
        watchingForContent = true;
        webView.post(new Runnable() {
            @Override
            public void run() {
                if (splash == null || webView == null) {
                    watchingForContent = false;
                    return;
                }
                final Runnable again = this;
                webView.evaluateJavascript(CONTENT_READY_JS, value -> {
                    // Answers are JSON: "site" / "other" in quotes.
                    boolean site = "\"site\"".equals(value);
                    // While a failed page waits for a silent retry, the
                    // WebView may still hold the page before it (the gate,
                    // the error screen), which isn't the site: keep waiting.
                    boolean other = "\"other\"".equals(value) && pendingSilentRetry == null
                            && (silentRetryCount == 0 || silentRetryWorkedAt > 0);
                    if (site) {
                        // The page works (a retry can be beaten by the page
                        // loading itself again): drop any retry still waiting.
                        cancelSilentRetry();
                        silentRetryWorkedAt = SystemClock.uptimeMillis();
                    }
                    if (site || other || splash == null) {
                        watchingForContent = false;
                        dismissSplash();
                    } else if (webView != null) {
                        webView.postDelayed(again, 250);
                    } else {
                        watchingForContent = false;
                    }
                });
            }
        });
    }

    /**
     * Runs once, just before the splash is first drawn. The window background
     * centres the mark in the whole window, but the splash sits below the
     * status bar (phones), so shift its contents to line up with that centre,
     * and put the wordmark and bar under the mark (about 52 dp below centre).
     */
    private final ViewTreeObserver.OnPreDrawListener splashAligner =
            new ViewTreeObserver.OnPreDrawListener() {
        @Override
        public boolean onPreDraw() {
            if (splash == null) {
                return true;
            }
            splash.getViewTreeObserver().removeOnPreDrawListener(this);
            float dp = getResources().getDisplayMetrics().density;
            View group = splash.getChildAt(0);
            View below = ((ViewGroup) group).getChildAt(1);
            View decor = getWindow().getDecorView();
            int[] at = new int[2];
            splash.getLocationInWindow(at);
            group.setTranslationX(decor.getWidth() / 2f - (at[0] + splash.getWidth() / 2f));
            group.setTranslationY(decor.getHeight() / 2f - (at[1] + splash.getHeight() / 2f));
            below.setY(splash.getHeight() / 2f + 76 * dp);
            return true;
        }
    };

    /** Fade the splash out, once it has been up for its minimum time. */
    private void dismissSplash() {
        if (splash == null) {
            return;
        }
        final FrameLayout leaving = splash;
        // Its own pulse: a new splash may start while this one fades out.
        final ObjectAnimator pulse = splashPulse;
        splash = null;
        splashPulse = null;
        if (webView != null) {
            webView.removeCallbacks(splashTimeout);
        }
        long wait = Math.max(0, splashMinMs - (SystemClock.uptimeMillis() - splashShownAt));
        leaving.animate().alpha(0f).setStartDelay(wait).setDuration(450)
                .withEndAction(() -> {
                    if (pulse != null) {
                        pulse.cancel();
                    }
                    ViewGroup parent = (ViewGroup) leaving.getParent();
                    if (parent != null) {
                        parent.removeView(leaving);
                    }
                });
    }

    /**
     * The splash has been up the maximum time. Normally we take it down so a
     * slow-but-working site shows its own loading UI. But if we're on
     * cinejoy.pk and it still hasn't drawn anything (PAGE_BLANK_JS), the page
     * is blank. Load it again behind the splash (up to SILENT_RETRIES times,
     * each with another SPLASH_MAX_MS to draw), then show the error screen
     * instead of revealing a white page. The error page's own onPageFinished
     * takes the splash down, so there's no flash of white in between.
     */
    private void onSplashTimeout() {
        if (splash == null || webView == null || !isCineJoyUrl(pageUrl)) {
            dismissSplash();
            return;
        }
        final String blankUrl = pageUrl;
        webView.evaluateJavascript(PAGE_BLANK_JS, value -> {
            if (!"true".equals(value) || webView == null) {
                dismissSplash();
                return;
            }
            long delay = takeSilentRetry(blankUrl);
            if (delay >= 0) {
                webView.stopLoading();
                retrySilently(blankUrl, delay);
            } else {
                showErrorPage(blankUrl, 0, "BLENDY_BLANK");
            }
        });
    }

    /**
     * The splash's loading bar: a faint track with a neon segment (the
     * mark's cyan, magenta and red) sweeping across it.
     */
    static final class LoadingBar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint segment = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shift = new Matrix();
        private final RectF rect = new RectF();
        private LinearGradient gradient;
        private ValueAnimator sweep;
        private float phase;

        LoadingBar(Context context) {
            super(context);
            track.setColor(0x26FFFFFF);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            gradient = new LinearGradient(0, 0, w * 0.4f, 0,
                    new int[]{0xFF00E5FF, 0xFFE040FB, 0xFFFF3D57}, null, Shader.TileMode.CLAMP);
            segment.setShader(gradient);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            sweep = ValueAnimator.ofFloat(0f, 1f);
            sweep.setDuration(1300);
            sweep.setRepeatCount(ValueAnimator.INFINITE);
            sweep.setInterpolator(new AccelerateDecelerateInterpolator());
            sweep.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            sweep.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (sweep != null) {
                sweep.cancel();
                sweep = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, track);
            if (gradient == null) {
                return;
            }
            float len = w * 0.4f;
            float left = -len + (w + len) * phase;
            rect.set(Math.max(0, left), 0, Math.min(w, left + len), h);
            if (rect.width() <= 0) {
                return;
            }
            shift.setTranslate(left, 0);
            gradient.setLocalMatrix(shift);
            canvas.drawRoundRect(rect, r, r, segment);
        }
    }

    /**
     * Writing to the public Downloads folder needs a runtime permission on
     * Android 7–9. From Android 10 DownloadManager can write there without it.
     */
    private boolean needsStoragePermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED;
    }

    private void enqueueDownload(DownloadManager.Request request) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(request);
                Toast.makeText(getApplicationContext(),
                        "Download started", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(getApplicationContext(),
                    "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_STORAGE_PERMISSION || pendingDownload == null) {
            return;
        }
        DownloadManager.Request request = pendingDownload;
        pendingDownload = null;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            enqueueDownload(request);
        } else {
            Toast.makeText(getApplicationContext(),
                    "Storage permission is needed to download files", Toast.LENGTH_LONG).show();
        }
    }

    private static boolean isCineJoyUrl(String url) {
        String host = url == null ? null : Uri.parse(url).getHost();
        return host != null && (host.equals("cinejoy.pk") || host.endsWith(".cinejoy.pk"));
    }

    /** A cinejoy.pk player page (where playback happens). */
    private static boolean isWatchUrl(String url) {
        if (!isCineJoyUrl(url)) {
            return false;
        }
        String path = Uri.parse(url).getPath();
        return path != null && path.startsWith("/watch/");
    }

    /**
     * Keeps the screen from dimming and turning off while a film plays. The
     * WebView doesn't do this itself for cinejoy's player, so on phones the
     * screen went dark mid-film after the usual timeout unless the user
     * touched it. Paused, or away from the player, the usual timeout applies
     * again. A TV keeps it on for as long as a video page is open, so its
     * screensaver doesn't start over a paused film either.
     */
    private void updateKeepScreenOn() {
        if (filmPlaying || tvWatching) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** Send the WebView back to the account gate, which shows the paywall. */
    private void openPaywall() {
        loadOnUiThread(ACCOUNT_PAGE);
    }

    /**
     * This install's id: random, made once and kept with the app's data, so
     * signing in again on this device reuses its place in the account's
     * devices instead of taking another.
     */
    private synchronized String deviceId() {
        SharedPreferences p = getSharedPreferences("mkflix", MODE_PRIVATE);
        String id = p.getString("deviceId", "");
        if (id.isEmpty()) {
            id = java.util.UUID.randomUUID().toString();
            p.edit().putString("deviceId", id).apply();
        }
        return id;
    }

    /**
     * How the devices list names this one: the name its owner gave it in
     * Settings ("Wanjiru's Galaxy"), or else maker and model ("Samsung
     * SM-A515F", "Google Chromecast").
     */
    private String deviceName() {
        try {
            String own = android.provider.Settings.Global.getString(getContentResolver(), "device_name");
            if (own != null && !own.trim().isEmpty()) {
                own = own.trim();
                return own.length() > 100 ? own.substring(0, 100) : own;
            }
        } catch (Exception ignored) {
            // Not available on this device: fall back to maker and model.
        }
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (!maker.isEmpty()) {
            maker = Character.toUpperCase(maker.charAt(0)) + maker.substring(1);
        }
        String name = model.toLowerCase().startsWith(maker.toLowerCase()) ? model : (maker + " " + model).trim();
        if (name.isEmpty()) {
            name = isTv ? "Android TV" : "Android phone";
        }
        return name.length() > 100 ? name.substring(0, 100) : name;
    }

    private static String readAll(InputStream is) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toString("UTF-8");
    }

    /**
     * The "My Subscription" menu entry: the account gate opened on its
     * subscription page (a subscriber would otherwise go straight back to the
     * site).
     */
    private void openSubscription() {
        loadOnUiThread(ACCOUNT_PAGE + "#subscription");
    }

    private void loadOnUiThread(String url) {
        runOnUiThread(() -> {
            if (webView != null) {
                webView.loadUrl(url);
            }
        });
    }

    /**
     * A setting from assets/mkflix-config.json, or "": apiBase (the backend)
     * or updateUrl (a test release manifest instead of the real one).
     */
    private String readConfigValue(String key) {
        try {
            return new JSONObject(readAsset("mkflix-config.json")).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Read a text file shipped in assets, or "" if it can't be read. */
    private String readAsset(String name) {
        try (InputStream is = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Load the ad/tracker host blocklist shipped in assets. */
    private void loadAdBlockList() {
        try (InputStream is = getAssets().open("adblock-hosts.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim().toLowerCase();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    adHosts.add(line);
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Fast subdomain-aware check: walks up the host labels doing HashSet lookups. */
    private boolean isAdHost(String url) {
        try {
            String host = Uri.parse(url).getHost();
            if (host == null) {
                return false;
            }
            String domain = host.toLowerCase();
            while (true) {
                if (adHosts.contains(domain)) {
                    return true;
                }
                int dot = domain.indexOf('.');
                if (dot < 0) {
                    return false;
                }
                domain = domain.substring(dot + 1);
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * Blocked requests fail with 404 (like DNS-level blocking) instead of an
     * empty 200, so the page's scripts take their normal "resource failed"
     * path instead of choking on a bogus success.
     */
    private WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                Collections.<String, String>emptyMap(),
                new ByteArrayInputStream(new byte[0]));
    }

    /**
     * Ad-network "click-catchers": a transparent div covering the whole
     * screen at the top z-index (2147483647), added a few seconds after the
     * page loads. While it's there every swipe hits it instead of the page,
     * and a tap on it fires the ad's redirect. This rule lets touches pass
     * through it. Its inline style isn't !important, so this wins.
     */
    private static final String CLICK_CATCHER_CSS =
            "html>div[style*=\"2147483647\"],body>div[style*=\"2147483647\"]"
            + "{pointer-events:none!important}";

    /**
     * Cosmetic cleanup: remove ad iframes/embeds served from blocked hosts so
     * invisible ad containers can't sit over the page and swallow taps/swipes,
     * and neutralise click-catcher overlays (see CLICK_CATCHER_CSS).
     */
    private String adCleanupJs() {
        StringBuilder sb = new StringBuilder();
        sb.append("(function(){var H=[");
        boolean first = true;
        for (String h : adHosts) {
            if (!first) {
                sb.append(',');
            }
            sb.append('\'').append(h).append('\'');
            first = false;
        }
        sb.append("];function bad(u){u=(u||'').toLowerCase();");
        sb.append("for(var i=0;i<H.length;i++){if(u.indexOf(H[i])>=0)return true;}return false;}");
        sb.append("function clean(){var q=document.querySelectorAll('iframe,frame,embed,object');");
        sb.append("for(var i=0;i<q.length;i++){try{if(bad(q[i].src))q[i].remove();}catch(e){}}}");
        sb.append("if(!document.getElementById('mkflix-adguard')){var s=document.createElement('style');");
        sb.append("s.id='mkflix-adguard';s.textContent='").append(CLICK_CATCHER_CSS).append("';");
        sb.append("(document.head||document.documentElement).appendChild(s);}");
        sb.append("clean();setTimeout(clean,2000);})()");
        return sb.toString();
    }

    // Sites that may open in their own app or the browser when the user taps
    // a link to them (e.g. a trailer). Same list as the desktop app.
    private static final String[] EXTERNAL_ALLOW = {"youtube.com", "youtu.be", "vimeo.com"};

    /**
     * Navigation policy, matching the desktop app. Ad scripts on the site
     * try to escape the app: they redirect the page to an ad, or hand an
     * intent:// link to Chrome, often from a tap on an invisible overlay or
     * with no tap at all.
     *
     * - Pages: only cinejoy.pk loads in the app. A tapped link to YouTube or
     *   Vimeo opens in its app or the browser; anything else is dropped.
     *   Embedded players (sub-frames) are not affected.
     * - Other apps (tel:, Play Store, intent:, ...): only for a link the user
     *   tapped, and never for intents that just open a web page in a browser,
     *   which is how ads escape to Chrome. If nothing can handle the link it
     *   is swallowed, so the WebView never shows ERR_UNKNOWN_URL_SCHEME.
     *
     * Intents built from a web page are untrusted, so they are limited to
     * what a browser could open: BROWSABLE activities only, with any explicit
     * component or selector stripped. Without this a page could launch
     * arbitrary exported activities in other apps.
     */
    private boolean handleUrl(String url, boolean mainFrame, boolean userTapped) {
        if (url == null) {
            return true;
        }
        if (isWebUrl(url)) {
            if (!mainFrame) {
                return false; // embedded player or other sub-frame
            }
            if (isCineJoyUrl(url)) {
                loadingUrl = url; // before onPageStarted, which a fast SSL failure can beat
                return false; // load in the WebView
            }
            if (userTapped && isExternalAllowed(url)) {
                openExternally(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            }
            return true; // off-site: never loads in the app
        }
        if (!userTapped) {
            return true; // other apps open only from a real tap
        }
        Intent intent;
        try {
            if (url.startsWith("intent:")) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            }
        } catch (Exception e) {
            return true;
        }
        // An intent whose data is a web address just opens a page in some app,
        // normally Chrome (e.g. intent://ad.example#Intent;scheme=https;
        // package=com.android.chrome;end). That's the ad escape route; real
        // app links (tel:, market:, an app's own scheme) aren't http(s).
        String dataScheme = intent.getScheme();
        if ("http".equalsIgnoreCase(dataScheme) || "https".equalsIgnoreCase(dataScheme)) {
            return true;
        }

        if (!openExternally(intent)) {
            // No app installed: honour the page's web fallback, if it's on cinejoy.pk.
            String fallback = intent.getStringExtra("browser_fallback_url");
            if (isCineJoyUrl(fallback)) {
                loadingUrl = fallback;
                webView.loadUrl(fallback);
            }
        }
        return true; // consumed
    }

    /**
     * Launch an intent from a web page in another app, limited to BROWSABLE
     * activities with any explicit component or selector stripped. Returns
     * false if no app can handle it.
     */
    private boolean openExternally(Intent intent) {
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.setComponent(null);
        intent.setSelector(null);
        // Attempt the launch instead of checking resolveActivity() first: on
        // Android 11+ package visibility rules make resolveActivity() return
        // null for most apps unless they are declared in <queries>.
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (Exception e) {
            return true; // couldn't launch for another reason; don't fall back
        }
    }

    private static boolean isExternalAllowed(String url) {
        String host = Uri.parse(url).getHost();
        if (host == null) {
            return false;
        }
        host = host.toLowerCase(java.util.Locale.ROOT);
        for (String d : EXTERNAL_ALLOW) {
            if (host.equals(d) || host.endsWith("." + d)) {
                return true;
            }
        }
        return false;
    }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        decor.setSystemUiVisibility(flags);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    private void showSystemUi() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            // Exit fullscreen video first
            chromeClient.onHideCustomView();
        } else if (webView != null && isErrorPage(webView.getUrl())) {
            backFromErrorPage();
        } else if (webView != null && onGate()) {
            // The gate's own back arrow, where it shows one (the paywall, the
            // renew and subscription pages), knows where Back leads: back to
            // Football's match, the home screen or the site.
            webView.evaluateJavascript(GATE_BACK_JS, handled -> {
                if (!"true".equals(handled)) backInHistory();
            });
        } else {
            backInHistory();
        }
    }

    private static final String GATE_BACK_JS = "(function(){var b=document.getElementById('back-btn');"
            + "if(b&&!b.classList.contains('hidden')){b.click();return true}return false})()";

    private void backInHistory() {
        if (webView != null && webView.canGoBack()) {
            if (backLeadsToGate() && isCineJoyUrl(webView.getUrl())) {
                // The site's first page: Back goes to the home screen rather
                // than to the gate's last screen, which would just send the
                // user back here.
                webView.loadUrl(gateUrl("home"));
            } else {
                webView.goBack();
            }
        } else {
            super.onBackPressed();
        }
    }

    /** True when the page Back would return to is the gate. */
    private boolean backLeadsToGate() {
        WebBackForwardList history = webView.copyBackForwardList();
        int i = history.getCurrentIndex() - 1;
        return i >= 0 && history.getItemAtIndex(i).getUrl().startsWith(ACCOUNT_PAGE);
    }

    /**
     * Back from the error screen goes to the last page that worked. The
     * history behind it holds the failed page (going there would just fail
     * again) and possibly earlier error screens, so skip those; if nothing
     * else is left, leave the app.
     */
    private void backFromErrorPage() {
        WebBackForwardList history = webView.copyBackForwardList();
        int current = history.getCurrentIndex();
        for (int i = current - 1; i >= 0; i--) {
            String url = history.getItemAtIndex(i).getUrl();
            if (!isErrorPage(url) && !sameUrl(url, errorPageFailedUrl)) {
                webView.goBackOrForward(i - current);
                return;
            }
        }
        super.onBackPressed();
    }

    /**
     * Replace a failed page with assets/error.html (shared with the desktop
     * app), which explains the likely cause and offers Retry. The error's
     * name (net::ERR_...) is what the page uses to tell causes apart;
     * Android's own error codes are coarser than Chromium's.
     */
    private void showErrorPage(String failedUrl, int code, String desc) {
        errorPageFailedUrl = failedUrl;
        cancelSilentRetry();
        // The user's Retry tap gets its own silent retries.
        silentRetryUrl = null;
        silentRetryCount = 0;
        silentRetryWorkedAt = 0;
        String page = ERROR_PAGE + "?url=" + Uri.encode(failedUrl)
                + "&code=" + code + "&desc=" + Uri.encode(desc);
        // Posted so the WebView finishes handling the failure first.
        webView.post(() -> webView.loadUrl(page));
    }

    /**
     * Reload a failed page after {@code delay} ms behind the splash, giving
     * it a fresh SPLASH_MAX_MS to draw. Replaces any retry still waiting.
     */
    private void retrySilently(String url, long delay) {
        showSplash(0);
        cancelSilentRetry();
        pendingSilentRetry = () -> {
            pendingSilentRetry = null;
            if (webView == null) {
                return;
            }
            webView.loadUrl(url);
            if (splash != null) {
                webView.removeCallbacks(splashTimeout);
                webView.postDelayed(splashTimeout, SPLASH_MAX_MS);
            }
        };
        webView.postDelayed(pendingSilentRetry, delay);
    }

    private void cancelSilentRetry() {
        if (pendingSilentRetry != null && webView != null) {
            webView.removeCallbacks(pendingSilentRetry);
        }
        pendingSilentRetry = null;
    }

    /**
     * Claim a silent retry for a failed page. A different page from the one
     * last retried starts a fresh count, and so does the same page once it
     * has worked for SILENT_RETRY_OK_MS since its last retry.
     *
     * @return how long to wait before reloading it, or -1 when its silent
     *         retries are used up and the error screen should show
     */
    private static long takeSilentRetry(String url) {
        boolean workedSince = silentRetryWorkedAt > 0
                && SystemClock.uptimeMillis() - silentRetryWorkedAt >= SILENT_RETRY_OK_MS;
        if (!sameUrl(url, silentRetryUrl) || workedSince) {
            silentRetryUrl = url;
            silentRetryCount = 0;
        }
        silentRetryWorkedAt = 0;
        if (silentRetryCount >= SILENT_RETRIES) {
            return -1;
        }
        return SILENT_RETRY_DELAY_MS[silentRetryCount++];
    }

    private static boolean isErrorPage(String url) {
        return url != null && url.startsWith(ERROR_PAGE);
    }

    private static boolean isWebUrl(String url) {
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

    /** Same page, ignoring a #fragment and a trailing slash. */
    private static boolean sameUrl(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return normalise(a).equals(normalise(b));
    }

    private static String normalise(String url) {
        int hash = url.indexOf('#');
        String u = hash >= 0 ? url.substring(0, hash) : url;
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    /** Chromium's name for an SslError, so error.html can recognise it. */
    private static String sslErrorName(int primaryError) {
        switch (primaryError) {
            case SslError.SSL_UNTRUSTED:
                return "ERR_CERT_AUTHORITY_INVALID";
            case SslError.SSL_IDMISMATCH:
                return "ERR_CERT_COMMON_NAME_INVALID";
            case SslError.SSL_EXPIRED:
            case SslError.SSL_NOTYETVALID:
            case SslError.SSL_DATE_INVALID:
                return "ERR_CERT_DATE_INVALID";
            default:
                return "ERR_CERT_INVALID";
        }
    }

    // --- TV remote ---------------------------------------------------------

    // Holding OK for Android's long-press time switches pointer mode on or off.
    private long okDownAt;
    private boolean okLongPressHandled;

    /**
     * TV remote handling that has to happen before keys reach the page:
     * - OK is decided on release, so a long press can toggle pointer mode
     *   without the page also seeing an OK. A short press is then passed to
     *   the page as a whole press.
     * - In pointer mode the arrows move the pointer, OK taps where it
     *   points, and Back leaves pointer mode.
     * Everything else (and everything on phones, or in fullscreen video)
     * goes the normal way: arrows and media keys reach mkflix-tv.js.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isTv || pointer == null || customView != null) {
            return super.dispatchKeyEvent(event);
        }
        int code = event.getKeyCode();
        int action = event.getAction();

        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    okDownAt = event.getDownTime();
                    okLongPressHandled = false;
                } else if (!okLongPressHandled && (event.isLongPress()
                        || event.getEventTime() - okDownAt >= ViewConfiguration.getLongPressTimeout())) {
                    okLongPressHandled = true;
                    togglePointer();
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP) {
                if (okLongPressHandled) {
                    okLongPressHandled = false;
                    return true;
                }
                if (pointer.isOn()) {
                    pointer.tap(webView);
                    return true;
                }
                super.dispatchKeyEvent(new KeyEvent(event.getDownTime(), event.getEventTime(),
                        KeyEvent.ACTION_DOWN, code, 0, event.getMetaState(), event.getDeviceId(),
                        event.getScanCode(), event.getFlags(), event.getSource()));
                return super.dispatchKeyEvent(event);
            }
        }

        if (pointer.isOn()) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (action == KeyEvent.ACTION_DOWN) {
                        pointer.move(code, event.getRepeatCount(), webView);
                    }
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    if (action == KeyEvent.ACTION_UP) {
                        togglePointer();
                    }
                    return true;
                default:
                    break;
            }
        }
        // Browsing the site with the arrows: after a few presses, the first
        // time ever, the banner says pointer mode exists.
        if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && isCineJoyUrl(pageUrl)
                && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            hint.onArrowPress();
        }
        return super.dispatchKeyEvent(event);
    }

    private void togglePointer() {
        pointer.setOn(!pointer.isOn());
        hint.onPointerToggled(pointer.isOn());
    }

    /**
     * TV banner, top right below the site's menu bar, that teaches pointer mode. Most remote users never
     * find the long press on OK on their own, and need it where arrow-key
     * navigation can't reach (the player's subtitle and settings menus).
     *
     * - The first time someone browses with the arrows after installing, a
     *   few presses in, it says once that holding OK gives a pointer.
     * - When mkflix-tv.js reports two arrow presses in a row that went
     *   nowhere, it says so again, at most once per page each time the
     *   app runs.
     * - Both stop for good once pointer mode has been turned on twice: by
     *   then the user knows it.
     * It also confirms pointer mode turning on and off, every time.
     *
     * It never takes focus or keys, so the remote keeps working while it
     * shows, and it fades out by itself. What it has shown is kept in the
     * app's own preferences, so signing out or the site clearing its data
     * doesn't bring the hints back.
     */
    static final class TvHint extends LinearLayout {
        private static final String PREFS = "mkflix_tv_hints";
        private static final int LEARNED_AFTER = 2;   // times pointer mode was turned on
        private static final int BROWSE_AFTER = 3;    // arrow presses before the first-browse hint
        private static final long HINT_MS = 7000;
        private static final long CONFIRM_MS = 4000;

        private final SharedPreferences prefs;
        private final TextView message;
        private final float density;
        private final Set<String> stuckShownOn = new HashSet<>();
        private final Runnable hideNow = this::hide;
        private int arrowPresses;

        TvHint(Context context) {
            super(context);
            prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            density = context.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setFocusable(false);
            setClickable(false);
            setVisibility(GONE);
            int pad = dp(14);
            setPadding(pad, dp(12), dp(18), dp(12));
            GradientDrawable card = new GradientDrawable();
            card.setColor(0xEE111118);
            card.setCornerRadius(dp(14));
            card.setStroke(dp(2), 0xFFE040FB);
            setBackground(card);

            // A drawing of the remote's OK button.
            TextView ok = new TextView(context);
            ok.setText("OK");
            ok.setTextColor(0xFFFFFFFF);
            ok.setTextSize(13);
            ok.setTypeface(Typeface.DEFAULT_BOLD);
            ok.setGravity(Gravity.CENTER);
            GradientDrawable button = new GradientDrawable();
            button.setShape(GradientDrawable.OVAL);
            button.setColor(0xFF1E1E2A);
            button.setStroke(dp(2), 0xFF00E5FF);
            ok.setBackground(button);
            LayoutParams okSize = new LayoutParams(dp(40), dp(40));
            okSize.setMarginEnd(dp(14));
            addView(ok, okSize);

            message = new TextView(context);
            message.setTextColor(0xFFFFFFFF);
            message.setTextSize(16);
            message.setMaxWidth(dp(380));
            message.setLineSpacing(0, 1.15f);
            addView(message);
        }

        FrameLayout.LayoutParams layoutParams() {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            // Below cinejoy.pk's top menu bar, so the menu stays visible while
            // the banner shows, and clear of the edges TVs can crop
            // (overscan). Subtitles sit at the bottom, well away from it.
            lp.setMargins(0, dp(80), dp(48), 0);
            return lp;
        }

        private int dp(float v) {
            return Math.round(v * density);
        }

        private boolean learned() {
            return prefs.getInt("pointerUses", 0) >= LEARNED_AFTER;
        }

        void onArrowPress() {
            if (learned() || prefs.getBoolean("browseHintShown", false)) {
                return;
            }
            if (++arrowPresses < BROWSE_AFTER) {
                return;
            }
            prefs.edit().putBoolean("browseHintShown", true).apply();
            show("Tip: hold OK on your remote to get a pointer you can move with the arrows.", HINT_MS);
        }

        /** The arrows went nowhere twice in a row on this page (from mkflix-tv.js). */
        void onStuck(String page) {
            if (learned() || !stuckShownOn.add(page == null ? "" : page)) {
                return;
            }
            show("Can't reach something? Hold OK for a pointer you can move with the arrows.", HINT_MS);
        }

        void onPointerToggled(boolean on) {
            if (on) {
                prefs.edit().putInt("pointerUses", prefs.getInt("pointerUses", 0) + 1).apply();
                show("Pointer on: the arrows move it and OK taps. Hold OK or press Back to turn it off.",
                        CONFIRM_MS);
            } else {
                show("Pointer off", 1500);
            }
        }

        private void show(String text, long ms) {
            message.setText(text);
            removeCallbacks(hideNow);
            animate().cancel();
            if (getVisibility() != VISIBLE) {
                setAlpha(0f);
                setVisibility(VISIBLE);
            }
            bringToFront();
            animate().alpha(1f).setDuration(200).start();
            postDelayed(hideNow, ms);
        }

        private void hide() {
            animate().alpha(0f).setDuration(300).withEndAction(() -> setVisibility(GONE)).start();
        }
    }

    /**
     * TV pointer mode: a cursor drawn over the page, moved with the remote's
     * arrows, for anything arrow-key navigation can't reach. OK sends a tap
     * at the pointer; pushing past a screen edge swipes the page (or a row
     * of posters) under the pointer, so it scrolls.
     */
    static final class TvPointer extends View {
        private final float density;
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x = -1, y = -1;
        private boolean on;

        TvPointer(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            setVisibility(GONE);
            setFocusable(false);
            setClickable(false);
            glow.setColor(0x6600E5FF);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(3 * density);
            ring.setColor(0xFFE040FB);
            dot.setColor(0xFFFFFFFF);
        }

        boolean isOn() {
            return on;
        }

        void setOn(boolean value) {
            on = value;
            if (on && x < 0) {
                // Start in the middle. Measure the parent: while this view
                // is hidden (GONE) it isn't laid out, so its own size is 0.
                View parent = (View) getParent();
                x = parent.getWidth() / 2f;
                y = parent.getHeight() / 2f;
            }
            setVisibility(on ? VISIBLE : GONE);
            invalidate();
        }

        void move(int keyCode, int repeat, WebView web) {
            // Starts fine-grained, speeds up while the arrow is held.
            float step = density * Math.min(6 + repeat * 3, 40);
            float dx = 0, dy = 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) dx = -step;
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) dx = step;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) dy = -step;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) dy = step;
            View parent = (View) getParent();
            int w = parent.getWidth(), h = parent.getHeight();
            float nx = Math.max(0, Math.min(w - 1, x + dx));
            float ny = Math.max(0, Math.min(h - 1, y + dy));
            if (nx != x + dx || ny != y + dy) {
                // At an edge: swipe the content under the pointer the other
                // way, so more of it comes into view in the pointer's direction.
                float dist = (dx != 0 ? w : h) / 3f;
                swipe(web, x, y, x - Math.signum(dx) * dist, y - Math.signum(dy) * dist);
            }
            x = nx;
            y = ny;
            invalidate();
        }

        void tap(WebView web) {
            long t = SystemClock.uptimeMillis();
            touch(web, MotionEvent.ACTION_DOWN, t, t, x, y);
            touch(web, MotionEvent.ACTION_UP, t, t + 60, x, y);
        }

        /**
         * A drag from (x0,y0) to (x1,y1). It moves over ~250 ms and then holds
         * still before lifting, so the page scrolls by the drag distance and
         * stops, instead of treating it as a fling and racing to the end.
         */
        private static void swipe(WebView web, float x0, float y0, float x1, float y1) {
            final long start = SystemClock.uptimeMillis();
            final int steps = 15;
            touch(web, MotionEvent.ACTION_DOWN, start, start, x0, y0);
            for (int i = 1; i <= steps; i++) {
                final float f = i / (float) steps;
                web.postDelayed(() -> touch(web, MotionEvent.ACTION_MOVE, start, SystemClock.uptimeMillis(),
                        x0 + (x1 - x0) * f, y0 + (y1 - y0) * f), i * 16L);
            }
            web.postDelayed(() -> touch(web, MotionEvent.ACTION_MOVE, start, SystemClock.uptimeMillis(), x1, y1),
                    steps * 16L + 150);
            web.postDelayed(() -> touch(web, MotionEvent.ACTION_UP, start, SystemClock.uptimeMillis(), x1, y1),
                    steps * 16L + 300);
        }

        private static void touch(WebView web, int action, long downTime, long time, float x, float y) {
            MotionEvent e = MotionEvent.obtain(downTime, time, action, x, y, 0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            web.dispatchTouchEvent(e);
            e.recycle();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!on) return;
            canvas.drawCircle(x, y, 18 * density, glow);
            canvas.drawCircle(x, y, 12 * density, ring);
            canvas.drawCircle(x, y, 3 * density, dot);
        }
    }

    // --- Subscription --------------------------------------------------------

    /**
     * The Blendy Play subscription as the app sees it. The gate hands the app
     * the session (saveSession) and the answer of its own /me/subscription
     * check (setSubscribed, accepted from the gate only), so the app doesn't
     * ask the backend a second time and the site can open at once. A page on
     * cinejoy.pk can't grant itself a subscription: the bridge refuses it
     * there. The answer is cached and persisted, read synchronously by the
     * enforcer, and refreshed in the background once it's stale, or when the
     * gate asks after a payment (refreshSubscription).
     *
     * The enforcer and the poster padlocks ask on every change to the page,
     * many times a second, so a background check must never multiply: only
     * one runs at a time, a failed one waits before the next (1 minute,
     * doubling to 15), and a rejected session (401/403) isn't retried until
     * the gate hands over a new one. Without this, a stale answer plus a slow
     * or failing backend sent a request per page change and could take up
     * every one of the server's web processes.
     */
    private final class Subscription {
        private static final String PREFS = "mkflix";
        // Re-check in the background if the cached answer is older than this.
        private static final long STALE_MS = 10 * 60 * 1000;
        // Wait after a failed check, doubling each time up to the maximum.
        private static final long RETRY_MIN_MS = 60 * 1000;
        private static final long RETRY_MAX_MS = 15 * 60 * 1000;

        private volatile boolean active;
        private volatile long checkedAt;
        private final AtomicBoolean inFlight = new AtomicBoolean(false);
        private volatile long retryAt;
        private volatile long retryDelay = RETRY_MIN_MS;
        // The backend refused this session; wait for the gate to send a new one.
        private volatile boolean rejected;
        private String apiBase = "";
        private String access = "";
        private String refresh = "";

        void load() {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            apiBase = p.getString("apiBase", "");
            access = p.getString("access", "");
            refresh = p.getString("refresh", "");
            active = p.getBoolean("active", false);
        }

        private void persist() {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString("apiBase", apiBase)
                    .putString("access", access)
                    .putString("refresh", refresh)
                    .putBoolean("active", active)
                    .apply();
        }

        void setSession(String apiBase, String access, String refresh) {
            this.apiBase = apiBase == null ? "" : apiBase;
            this.access = access == null ? "" : access;
            this.refresh = refresh == null ? "" : refresh;
            rejected = false;
            retryAt = 0;
            retryDelay = RETRY_MIN_MS;
            persist();
        }

        /** The gate's answer, just fetched from the backend with this session. */
        void setActive(boolean active) {
            this.active = active;
            checkedAt = System.currentTimeMillis();
            persist();
        }

        void clear() {
            apiBase = "";
            access = "";
            refresh = "";
            active = false;
            checkedAt = 0;
            persist();
        }

        boolean isActive() {
            long now = System.currentTimeMillis();
            if (now - checkedAt > STALE_MS && now >= retryAt && !rejected) {
                refreshAsync(); // non-blocking; the cached value is returned now
            }
            return active;
        }

        /** Check with the backend in the background, unless a check is already running. */
        void refreshAsync() {
            final String base = apiBase;
            final String token = access;
            if (base.isEmpty() || token.isEmpty() || !inFlight.compareAndSet(false, true)) {
                return;
            }
            new Thread(() -> {
                try {
                    int[] status = new int[2];
                    Boolean result = fetchActive(base, token, status);
                    if (status[1] == 1) {
                        // This device was signed out (from the devices list, or
                        // by a password change): stop playback and show the
                        // gate, which asks to sign in again.
                        clear();
                        cinejoySignOut();
                        openPaywall();
                    } else if (result != null) {
                        active = result;
                        checkedAt = System.currentTimeMillis();
                        retryDelay = RETRY_MIN_MS;
                        persist();
                    } else {
                        // 401/403: the session is no good; a retry would get
                        // the same answer. Anything else: back off.
                        if (status[0] == 401 || status[0] == 403) {
                            rejected = true;
                        }
                        retryAt = System.currentTimeMillis() + retryDelay;
                        retryDelay = Math.min(retryDelay * 2, RETRY_MAX_MS);
                    }
                } finally {
                    inFlight.set(false);
                }
            }).start();
        }

        /**
         * GET {base}/me/subscription: the `active` flag, or null on any
         * failure, with the HTTP status in status[0] (0 if there was no
         * answer) and status[1] set to 1 when the backend says this device
         * was signed out ("session_revoked"). Any other failure never becomes
         * "not subscribed": a transient blip or an expired access token
         * mustn't lock out a real subscriber.
         */
        private Boolean fetchActive(String base, String token, int[] status) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base + "/me/subscription").openConnection();
                conn.setRequestProperty("Authorization", "Bearer " + token);
                // Lets the backend refuse versions older than its minimum (426).
                conn.setRequestProperty("X-App-Version", updater.currentVersion());
                conn.setRequestProperty("X-App-Platform", "android");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                status[0] = conn.getResponseCode();
                if (status[0] == 401) {
                    InputStream err = conn.getErrorStream();
                    if (err != null) {
                        try (InputStream is = err) {
                            String body = readAll(is);
                            if ("session_revoked".equals(new JSONObject(body).optString("code"))) {
                                status[1] = 1;
                            }
                        }
                    }
                    return null;
                }
                if (status[0] != 200) {
                    return null;
                }
                try (InputStream is = conn.getInputStream()) {
                    return new JSONObject(readAll(is)).optBoolean("active", false);
                }
            } catch (Exception e) {
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }

    /** JavaScript bridge (window.MKFlixNative), used by the gate and enforcer. */
    private final class MkFlixBridge {
        /**
         * mkflix-tv.js: two arrow presses in a row on this page went nowhere.
         * It only shows a hint, so any page may call it.
         */
        @JavascriptInterface
        public void tvStuck(String page) {
            runOnUiThread(() -> {
                if (hint != null && (pointer == null || !pointer.isOn())) {
                    hint.onStuck(page);
                }
            });
        }

        /** mkflix-player.js: a film started or stopped playing. */
        @JavascriptInterface
        public void setPlaying(boolean playing) {
            if (!isCineJoyUrl(pageUrl)) {
                return;
            }
            runOnUiThread(() -> {
                filmPlaying = playing;
                updateKeepScreenOn();
            });
        }

        // --- Picture-in-picture (mkflix-pip.js, on cinejoy.pk) ---

        /**
         * Whether this phone can do picture-in-picture at all. True even when
         * the user turned it off for the app: the button stays, and tapping
         * it explains how to turn it back on (showPipOffNote).
         */
        @JavascriptInterface
        public boolean pipAvailable() {
            return isCineJoyUrl(pageUrl) && pipSupported();
        }

        /**
         * The video started or stopped playing, changed size, or moved. x, y,
         * w and h are where its picture is on the page, in CSS pixels.
         */
        @JavascriptInterface
        public void pipState(boolean playing, int width, int height, int x, int y, int w, int h) {
            if (!isCineJoyUrl(pageUrl)) {
                return;
            }
            runOnUiThread(() -> {
                pipPictureCss[0] = x;
                pipPictureCss[1] = y;
                pipPictureCss[2] = w;
                pipPictureCss[3] = h;
                setPipState(playing, width, height);
            });
        }

        /** The player's picture-in-picture button. */
        @JavascriptInterface
        public void enterPip() {
            if (!isCineJoyUrl(pageUrl)) {
                return;
            }
            runOnUiThread(() -> {
                if (MainActivity.this.enterPip()) {
                    return;
                }
                callPipJs("failed()");
                if (pipSupported() && !pipAllowed()) {
                    showPipOffNote();
                }
            });
        }

        @JavascriptInterface
        public String getApiBase() {
            return apiBaseConfig;
        }

        @JavascriptInterface
        public void saveSession(String apiBase, String access, String refresh) {
            subscription.setSession(apiBase, access, refresh);
        }

        @JavascriptInterface
        public void clearSession() {
            subscription.clear();
            cinejoySignOut();
        }

        // --- CineJoy account (see the CineJoy account section) ---

        /** The gate: the number saved on the Blendy Play account ("" for none). */
        @JavascriptInterface
        public void setCinejoyNumber(String number) {
            if (onGate()) {
                cinejoyPrefs().edit().putString(CJ_NUMBER, validCinejoyNumber(number)).apply();
            }
        }

        /** The gate: a number CineJoy gave this device that Blendy Play hasn't saved yet. */
        @JavascriptInterface
        public String getCinejoyPending() {
            return onGate() ? cinejoyPrefs().getString(CJ_PENDING, "") : "";
        }

        /** The gate saved it; kept if a newer one arrived meanwhile. */
        @JavascriptInterface
        public void cinejoyPendingSaved(String number) {
            if (onGate() && cinejoyPrefs().getString(CJ_PENDING, "").equals(number)) {
                cinejoyPrefs().edit().remove(CJ_PENDING).apply();
            }
        }

        /** The gate: open CineJoy on its "create a code" panel. */
        @JavascriptInterface
        public void createCinejoyCode() {
            if (onGate()) {
                cinejoyPrefs().edit().putBoolean(CJ_CREATE, true).apply();
                loadOnUiThread(CINEJOY_CREATE_URL);
            }
        }

        /** mkflix-cinejoy.js: the saved number, to sign this device in to CineJoy. */
        @JavascriptInterface
        public String getCinejoyNumber() {
            return isCineJoyUrl(pageUrl) ? cinejoyPrefs().getString(CJ_NUMBER, "") : "";
        }

        /** mkflix-cinejoy.js: whether to open the create panel (true once). */
        @JavascriptInterface
        public boolean takeCinejoyCreate() {
            if (!isCineJoyUrl(pageUrl) || !cinejoyPrefs().getBoolean(CJ_CREATE, false)) {
                return false;
            }
            cinejoyPrefs().edit().remove(CJ_CREATE).apply();
            return true;
        }

        /** mkflix-cinejoy.js: whether to sign CineJoy out (true once). */
        @JavascriptInterface
        public boolean takeCinejoySignOut() {
            if (!isCineJoyUrl(pageUrl) || !cinejoyPrefs().getBoolean(CJ_SIGN_OUT, false)) {
                return false;
            }
            cinejoyPrefs().edit().remove(CJ_SIGN_OUT).apply();
            return true;
        }

        /**
         * mkflix-cinejoy.js: CineJoy signed this device in to an account the
         * app didn't know (a code created or keyed in on CineJoy). Kept until
         * the gate saves it to the Blendy Play account.
         */
        @JavascriptInterface
        public void cinejoySignedIn(String number) {
            String n = validCinejoyNumber(number);
            if (isCineJoyUrl(pageUrl) && !n.isEmpty()) {
                cinejoyPrefs().edit().putString(CJ_NUMBER, n).putString(CJ_PENDING, n).apply();
            }
        }

        /**
         * mkflix-cinejoy.js: CineJoy refused to create a code for now (too
         * many from this network); back to the subscription page, which says so.
         */
        @JavascriptInterface
        public void cinejoyBusy() {
            if (isCineJoyUrl(pageUrl)) {
                loadOnUiThread(ACCOUNT_PAGE + "#subscription-busy");
            }
        }

        /** mkflix-cinejoy.js: the code was created; back to the subscription page. */
        @JavascriptInterface
        public void cinejoyCreated() {
            if (isCineJoyUrl(pageUrl)) {
                openSubscription();
            }
        }

        @JavascriptInterface
        public void refreshSubscription() {
            subscription.refreshAsync();
        }

        /** The gate's /me/subscription answer. Ignored from any other page. */
        @JavascriptInterface
        public void setSubscribed(boolean active) {
            if (onGate()) {
                subscription.setActive(active);
            }
        }

        /** The gate is about to open the site: cover the wait with the splash. */
        @JavascriptInterface
        public void showSplash() {
            if (onGate()) {
                runOnUiThread(() -> MainActivity.this.showSplash(0));
            }
        }

        /** The gate is showing a screen: take the splash down. */
        @JavascriptInterface
        public void hideSplash() {
            if (onGate()) {
                runOnUiThread(MainActivity.this::dismissSplash);
            }
        }

        @JavascriptInterface
        public boolean isSubscribed() {
            return subscription.isActive();
        }

        // The Football mini app (FootballActivity); only the gate may open it.
        @JavascriptInterface
        public void openFootball(String matchId) {
            if (onGate()) {
                runOnUiThread(() -> MainActivity.this.openFootball(matchId));
            }
        }

        @JavascriptInterface
        public boolean hasFootball() {
            return MainActivity.this.hasFootball();
        }

        // mkflix-menu.js on cinejoy.pk: the mini app switches, through the gate.
        @JavascriptInterface
        public void openHome() {
            loadOnUiThread(gateUrl("home"));
        }

        @JavascriptInterface
        public void switchToFootball() {
            loadOnUiThread(gateUrl("open=football"));
        }

        @JavascriptInterface
        public void openPaywall() {
            MainActivity.this.openPaywall();
        }

        @JavascriptInterface
        public void openSubscription() {
            MainActivity.this.openSubscription();
        }

        // Version and platform, sent to the backend as X-App-Version / X-App-Platform.
        @JavascriptInterface
        public String getAppVersion() {
            return updater.currentVersion();
        }

        @JavascriptInterface
        public String getPlatform() {
            return "android";
        }

        // This install's id and name, sent when signing in (the devices list).
        @JavascriptInterface
        public String getDeviceId() {
            return deviceId();
        }

        @JavascriptInterface
        public String getDeviceName() {
            return deviceName();
        }

        // In-app updates. The answers come back through window.mkflixUpdateState,
        // mkflixUpdateProgress and mkflixUpdateResult in the gate.
        @JavascriptInterface
        public void checkUpdate() {
            if (!onGate()) {
                return;
            }
            new Thread(() -> {
                String json;
                try {
                    json = updater.check().toString();
                } catch (Exception e) {
                    json = "{\"status\":\"error\"}";
                }
                callGate("mkflixUpdateState", JSONObject.quote(json));
            }).start();
        }

        @JavascriptInterface
        public void startUpdate() {
            if (!onGate()) {
                return;
            }
            new Thread(() -> {
                try {
                    java.io.File apk = updater.download((received, total) ->
                            callGate("mkflixUpdateProgress", received + "," + total));
                    runOnUiThread(() -> {
                        try {
                            AppUpdater.InstallStep step = updater.install(apk);
                            sendUpdateResult(true, step == AppUpdater.InstallStep.PERMISSION ? "permission" : "prompt", null);
                        } catch (Exception e) {
                            sendUpdateResult(false, null, "The update couldn't be installed. Try again.");
                        }
                    });
                } catch (SecurityException e) {
                    sendUpdateResult(false, null, e.getMessage());
                } catch (Exception e) {
                    sendUpdateResult(false, null, "The update didn't download. Check your connection and try again.");
                }
            }).start();
        }

        @JavascriptInterface
        public void dismissUpdate(String version) {
            if (onGate() && version != null) {
                updater.dismiss(version);
            }
        }

        @JavascriptInterface
        public void openDownloads() {
            if (!onGate()) {
                return;
            }
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(updater.downloadsPage())));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(MainActivity.this, updater.downloadsPage(), Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    // --- CineJoy account ------------------------------------------------------

    /*
     * One sign-in for both. CineJoy keeps progress and lists under a 16-digit
     * number (its only credential), and Blendy Play saves that number on the
     * user's account. mkflix-cinejoy.js, on cinejoy.pk:
     *   - signs the device in to CineJoy with the saved number;
     *   - reports a number CineJoy signed in with that the app didn't know
     *     (created or keyed in there), which the gate then saves (CJ_PENDING);
     *   - after the email is confirmed, opens CineJoy's own "create" panel
     *     (CJ_CREATE), where the user passes CineJoy's captcha themselves;
     *   - signs CineJoy out when Blendy Play signs out (CJ_SIGN_OUT).
     * The CineJoy account stays optional: with no number nothing happens.
     */
    private static final String CINEJOY_CREATE_URL = "https://cinejoy.pk/settings";
    private static final String CJ_NUMBER = "cjNumber";
    private static final String CJ_PENDING = "cjPending";
    private static final String CJ_CREATE = "cjCreate";
    private static final String CJ_SIGN_OUT = "cjSignOut";

    private SharedPreferences cinejoyPrefs() {
        return getSharedPreferences("mkflix", MODE_PRIVATE);
    }

    private static String validCinejoyNumber(String number) {
        String n = number == null ? "" : number.replaceAll("\\s+", "");
        return n.matches("\\d{16}") ? n : "";
    }

    /** Forget the number and sign CineJoy out the next time a page there loads. */
    private void cinejoySignOut() {
        cinejoyPrefs().edit().remove(CJ_NUMBER).remove(CJ_PENDING).remove(CJ_CREATE)
                .putBoolean(CJ_SIGN_OUT, true).apply();
    }

    private boolean onGate() {
        return pageUrl.startsWith(ACCOUNT_PAGE);
    }

    /** Call window.<fn>(<args>) in the gate, if it's still the page showing. */
    private void callGate(String fn, String args) {
        runOnUiThread(() -> {
            if (webView != null && onGate()) {
                webView.evaluateJavascript("window." + fn + " && window." + fn + "(" + args + ")", null);
            }
        });
    }

    private void sendUpdateResult(boolean ok, String mode, String message) {
        try {
            JSONObject r = new JSONObject().put("ok", ok);
            if (mode != null) {
                r.put("mode", mode);
            }
            if (message != null) {
                r.put("message", message);
            }
            callGate("mkflixUpdateResult", JSONObject.quote(r.toString()));
        } catch (Exception ignored) {
            // JSONObject.put only throws for invalid numbers
        }
    }

    // --- Picture-in-picture --------------------------------------------------
    //
    // On phones (Android 8+), a film can shrink into Android's floating
    // window: with the player's own picture-in-picture button, or by leaving
    // the app while it plays (Home, or the recent-apps gesture). The floating
    // window is this whole activity made small; mkflix-pip.js hides the
    // player's bars in it, and Android draws play/pause and 10-second skip
    // buttons on it, which come back here as ACTION_PIP_CONTROL broadcasts.
    // Closing the window stops playback (onStop). Never on a TV.

    private boolean pipSupported() {
        return Build.VERSION.SDK_INT >= 26 && !isTv
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /** Supported, and not turned off for this app in Android's settings. */
    @SuppressWarnings("deprecation")
    private boolean pipAllowed() {
        if (!pipSupported()) {
            return false;
        }
        AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        return ops == null || ops.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    /**
     * The player's picture-in-picture button, tapped while the user has
     * turned picture-in-picture off for the app. There's no permission to
     * request: it's on for every app unless switched off in Settings, so
     * say where to switch it back on. Leaving the app mid-film with it off
     * stays quiet (the film just pauses).
     */
    private void showPipOffNote() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Picture-in-picture is off")
                .setMessage("To keep a film playing in a small window while you use other apps, "
                        + "turn on picture-in-picture for Blendy Play in Settings.")
                .setPositiveButton("Open Settings", (dialog, which) -> openPipSettings())
                .setNegativeButton("Not now", null)
                .show();
    }

    /** Blendy Play's picture-in-picture switch, or its app page where that's missing. */
    private void openPipSettings() {
        Uri app = Uri.parse("package:" + getPackageName());
        try {
            startActivity(new Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", app));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
            } catch (ActivityNotFoundException ignored) {
                // no settings app to open
            }
        }
    }

    private void setPipState(boolean playing, int width, int height) {
        boolean nowPlaying = playing && webView != null && isWatchUrl(webView.getUrl());
        if (width > 0 && height > 0) {
            pipVideoWidth = width;
            pipVideoHeight = height;
        }
        pipPlaying = nowPlaying;
        updatePipParams();
    }

    /** Opens the floating window; false when it can't open now. */
    private boolean enterPip() {
        if (!pipAllowed() || webView == null || splash != null || isInPictureInPictureMode()
                || !isWatchUrl(webView.getUrl())) {
            return false;
        }
        try {
            return enterPictureInPictureMode(pipParams());
        } catch (RuntimeException e) {
            // IllegalStateException when the phone refuses it after all.
            return false;
        }
    }

    private PictureInPictureParams pipParams() {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder();
        // Android refuses shapes wider than 2.39:1 or taller than 1:2.39.
        float ratio = pipVideoWidth / (float) pipVideoHeight;
        if (ratio > 2.39f) {
            b.setAspectRatio(new Rational(239, 100));
        } else if (ratio < 1 / 2.39f) {
            b.setAspectRatio(new Rational(100, 239));
        } else {
            b.setAspectRatio(new Rational(pipVideoWidth, pipVideoHeight));
        }
        java.util.List<RemoteAction> actions = new java.util.ArrayList<>();
        actions.add(pipAction(android.R.drawable.ic_media_rew, "Back 10 seconds", "back", 1));
        actions.add(pipPlaying
                ? pipAction(android.R.drawable.ic_media_pause, "Pause", "toggle", 2)
                : pipAction(android.R.drawable.ic_media_play, "Play", "toggle", 2));
        actions.add(pipAction(android.R.drawable.ic_media_ff, "Forward 10 seconds", "forward", 3));
        b.setActions(actions);
        android.graphics.Rect hint = pipSourceRect();
        if (hint != null) {
            b.setSourceRectHint(hint);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            // Android 12+: leaving the app while a film plays opens the
            // window by itself, with a smooth animation. Earlier versions go
            // through onUserLeaveHint instead.
            b.setAutoEnterEnabled(pipPlaying && splash == null);
            b.setSeamlessResizeEnabled(false);
        }
        return b.build();
    }

    /**
     * Where the film's picture is, in the window's pixels, from what
     * mkflix-pip.js reported. With it, Android zooms the picture itself into
     * the floating window; without it, Android covers the app with its icon
     * on a plain card (white on a phone in light mode) while it shrinks.
     * Null when unknown, and in the WebView's own fullscreen, where the page
     * isn't what's on screen.
     */
    private android.graphics.Rect pipSourceRect() {
        if (webView == null || customView != null || pipPictureCss[2] <= 0 || pipPictureCss[3] <= 0) {
            return null;
        }
        // A CSS pixel is one dp: phones get the page at the device's width
        // (the TV's 1280px page never gets here).
        float dp = getResources().getDisplayMetrics().density;
        int[] at = new int[2];
        webView.getLocationInWindow(at);
        android.graphics.Rect r = new android.graphics.Rect(
                at[0] + Math.round(pipPictureCss[0] * dp),
                at[1] + Math.round(pipPictureCss[1] * dp),
                at[0] + Math.round((pipPictureCss[0] + pipPictureCss[2]) * dp),
                at[1] + Math.round((pipPictureCss[1] + pipPictureCss[3]) * dp));
        if (!r.intersect(at[0], at[1], at[0] + webView.getWidth(), at[1] + webView.getHeight())) {
            return null;
        }
        return r;
    }

    private RemoteAction pipAction(int icon, String title, String command, int requestCode) {
        Intent intent = new Intent(ACTION_PIP_CONTROL)
                .setPackage(getPackageName())
                .putExtra("command", command);
        PendingIntent pending = PendingIntent.getBroadcast(this, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new RemoteAction(Icon.createWithResource("android", icon), title, title, pending);
    }

    /** Keeps Android's copy of the window's shape, buttons and auto-open current. */
    private void updatePipParams() {
        if (!pipAllowed()) {
            return;
        }
        try {
            setPictureInPictureParams(pipParams());
        } catch (RuntimeException ignored) {
            // e.g. turned off for the app while it was running
        }
    }

    private void registerPipReceiver() {
        pipReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String command = intent.getStringExtra("command");
                // Only these three reach the page.
                if ("toggle".equals(command) || "back".equals(command) || "forward".equals(command)) {
                    callPipJs("control('" + command + "')");
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_PIP_CONTROL);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pipReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pipReceiver, filter);
        }
    }

    /** Calls window.__mkflixPip.<call> on the page, when it's there. */
    private void callPipJs(String call) {
        if (webView != null && isCineJoyUrl(webView.getUrl())) {
            webView.evaluateJavascript("window.__mkflixPip&&window.__mkflixPip." + call, null);
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Android 8–11: leaving the app mid-film. 12+ does this itself
        // (setAutoEnterEnabled).
        if (Build.VERSION.SDK_INT >= 26 && Build.VERSION.SDK_INT < 31 && pipPlaying) {
            enterPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        callPipJs("mode(" + inPip + ")");
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // In the floating window the activity is paused but still showing,
        // and the film should carry on; onStop pauses it once it's closed.
        if (webView != null && !isInPictureInPictureMode()) {
            webView.onPause();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (webView != null) {
            webView.onPause();
            // Nobody can see the film any more: the floating window was
            // closed, or the app went to the background without one.
            if (isCineJoyUrl(webView.getUrl())) {
                webView.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');if(v&&!v.paused)v.pause();})()", null);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        if (installReceiver != null) {
            try {
                unregisterReceiver(installReceiver);
            } catch (IllegalArgumentException ignored) {
                // not registered
            }
        }
        if (pipReceiver != null) {
            try {
                unregisterReceiver(pipReceiver);
            } catch (IllegalArgumentException ignored) {
                // not registered
            }
        }
        if (splashPulse != null) {
            splashPulse.cancel();
            splashPulse = null;
        }
        if (webView != null) {
            webView.removeCallbacks(splashTimeout);
            webView.loadUrl("about:blank");
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
