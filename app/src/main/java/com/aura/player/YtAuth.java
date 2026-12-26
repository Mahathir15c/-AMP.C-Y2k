package com.aura.player;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

/**
 * 14.7: the YouTube account for the built-in "YouTube (quick)" source.
 * <p>
 * Two ways to use YouTube, both optional:
 * <ul>
 * <li><b>Google sign-in</b>: the user signs in on Google's own page inside a WebView. AMP.C never sees the password; it
 * only keeps the session cookies YouTube sets afterwards, sealed with the Keystore (same vault as TIDAL), and sends
 * them back to YouTube only.</li>
 * <li><b>Guest</b>: no account at all. The player tries several YouTube clients in turn instead of stopping at the first
 * "Please sign in" answer.</li>
 * </ul>
 * Nothing here bypasses a sign-in: if YouTube still insists on one for a given video, the player says so.
 */
final class YtAuth {
    static final String ORIGIN = YtSession.ORIGIN;
    private static final String LOGIN = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue="
            + "https%3A%2F%2Fmusic.youtube.com%2F";
    /** Google refuses sign-in inside a WebView that announces itself as one ("wv"), so the page is shown with a plain mobile Chrome identity. */
    private static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private YtAuth() {
    }

    private static SharedPreferences sp() {
        return Main.I.getSharedPreferences("ytauth", 0);
    }

    static boolean signedIn() {
        return cookie().length() > 0;
    }

    static boolean guest() {
        return !signedIn() && sp().getBoolean("guest", false);
    }

    static void setGuest(boolean on) {
        sp().edit().putBoolean("guest", on).apply();
    }

    /** One line for the settings rows. */
    static String status() {
        return signedIn() ? "Signed in with Google" : guest() ? "Guest (no account)" : "Not chosen yet";
    }

    static String cookie() {
        try {
            String s = sp().getString("cookie", "");
            return s.length() == 0 ? "" : Tidal.open(s);
        } catch (Exception e) {
            return "";
        }
    }

    private static void saveCookie(String c) {
        try {
            sp().edit().putString("cookie", Tidal.seal(c)).putBoolean("guest", false).apply();
        } catch (Exception e) {
            Main.I.flash("COULD NOT STORE THE SIGN-IN SAFELY");
        }
    }

    static void signOut() {
        sp().edit().remove("cookie").putBoolean("guest", false).apply();
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) {
        }
    }

    /** Opens Google's own sign-in page on top of the current screen. Closes itself once YouTube Music has a session. */
    static void signIn() {
        final Main m = Main.I;
        final LinearLayout col = Y.col();
        col.setPadding(0, Y.dp(30.0f), 0, 0);
        final WebView w = new WebView(m);
        LinearLayout top = Y.row();
        top.setPadding(Y.dp(10.0f), Y.dp(6.0f), Y.dp(10.0f), Y.dp(6.0f));
        top.addView(Y.btn("Close", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    w.stopLoading();
                    w.destroy();
                } catch (Throwable ignored) {
                }
                m.pop();
            }
        }));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));
        col.addView(w, new LinearLayout.LayoutParams(-1, 0, 1.0f));

        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(UA);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            private boolean done;

            @Override
            public void onPageStarted(WebView v, String url, Bitmap icon) {
                check(v, url);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                check(v, url);
            }

            private void check(WebView v, String url) {
                if (done || url == null || !url.startsWith(ORIGIN)) {
                    return;
                }
                String c = CookieManager.getInstance().getCookie(ORIGIN);
                if (c != null && YtSession.sapisid(c) != null) {
                    done = true;
                    saveCookie(c);
                    CookieManager.getInstance().flush();
                    m.flash("SIGNED IN TO YOUTUBE");
                    StreamPlayer.error = "";
                    m.pop();
                    OpenSourceUi.refresh();
                }
            }
        });
        m.push(col);
        w.loadUrl(LOGIN);
    }
}
