package no.minitv.app;

import android.annotation.SuppressLint;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Home Control: Home Assistant-dashboardet vist inne i appen, under appens egen meny.
 * Egen WebView som bare kan åpne dashboardets egen adresse. Ingen tilgang til appens funksjoner (ingen JS-bro),
 * ingen filtilgang, ingen tillatelser (kamera/mikrofon/posisjon), ingen nedlastinger, ingen nye vinduer.
 * Innloggingen ligger i Home Assistants egen opprinnelse (localStorage), som appen selv ikke kan lese.
 * Adressen kommer fra appens lokale innstillinger – den finnes ikke i koden.
 */
@CapacitorPlugin(name = "HomeControl")
public class HomeControlPlugin extends Plugin {
    private WebView hc;
    private String hcUrl = "", hcOrigin = "";
    private boolean ready = false, want = false, failed = false;
    private int topCss = 0, botCss = 0;
    private PluginCall pendingLogout = null;
    private OnBackPressedCallback backCb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable killer = this::destroyView;
    /* TV: piltastene på fjernkontrollen flytter fokus mellom knappene i dashboardet (endrer ikke Home Assistant) */
    private static final String NAV_JS = "(function(){if(window.__eskNav)return;window.__eskNav=1;\nvar SEL='button,a[href],input,select,textarea,[role=button],[role=tab],[role=link],[role=switch],[role=checkbox],[role=slider],[role=menuitem],[role=option],[tabindex]:not([tabindex=\"-1\"]),ha-card[clickable],ha-icon-button,mwc-button,ha-button';\nvar cur=null,cache=null,cacheT=0;\nfunction dlg(){var f=null;(function walk(r){if(f)return;var els=r.querySelectorAll('ha-dialog[open],ha-md-dialog[open],mwc-dialog[open],dialog[open],ha-more-info-dialog');for(var i=0;i<els.length;i++){f=els[i]}var all=r.querySelectorAll('*');for(var j=0;j<all.length&&!f;j++){if(all[j].shadowRoot)walk(all[j].shadowRoot)}})(document);return f}\nfunction collect(root){var out=[];(function walk(r){var all=r.querySelectorAll('*');for(var i=0;i<all.length;i++){var el=all[i];try{if(el.matches(SEL))out.push(el)}catch(e){}if(el.shadowRoot)walk(el.shadowRoot)}})(root.shadowRoot||root);if(root!==document&&root.matches&&root.matches(SEL))out.push(root);return out}\nfunction vis(el){var r=el.getBoundingClientRect();if(r.width<6||r.height<6)return null;if(r.bottom<-2000||r.top>innerHeight+4000)return null;if(el.disabled||el.getAttribute('aria-disabled')==='true'||el.getAttribute('aria-hidden')==='true')return null;if(el.checkVisibility&&!el.checkVisibility({checkOpacity:true,checkVisibilityCSS:true}))return null;return r}\nfunction cands(){var now=Date.now();if(cache&&now-cacheT<1200)return cache;var d=dlg();var list=collect(d||document),seen={},out=[];for(var i=0;i<list.length;i++){var el=list[i],r=vis(el);if(!r)continue;var k=Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+','+Math.round(r.height);if(seen[k])continue;seen[k]=1;out.push({el:el,r:r})}cache=out;cacheT=now;return out}\nfunction mark(el){if(cur&&cur!==el){try{cur.style.outline=cur.__eo||'';cur.style.outlineOffset=cur.__eoo||''}catch(e){}}cur=el;if(!el)return;el.__eo=el.style.outline;el.__eoo=el.style.outlineOffset;el.style.outline='3px solid #8ab4ff';el.style.outlineOffset='2px'}\nfunction go(el){if(!el)return;try{if(!el.hasAttribute('tabindex')&&!/^(BUTTON|A|INPUT|SELECT|TEXTAREA)$/.test(el.tagName))el.setAttribute('tabindex','-1');el.focus({preventScroll:true})}catch(e){}try{el.scrollIntoView({block:'nearest',inline:'nearest'})}catch(e){}mark(el);cache=null}\nfunction move(dir){var cs=cands();if(!cs.length)return;var c=cur&&cur.isConnected?cur:null,cr=c?c.getBoundingClientRect():null;\n  if(!cr){var best=null;for(var i=0;i<cs.length;i++){var r=cs[i].r;if(r.top<0||r.top>innerHeight)continue;if(!best||r.top+r.left*0.3<best.r.top+best.r.left*0.3)best=cs[i]}go((best||cs[0]).el);return}\n  var cx=cr.left+cr.width/2,cy=cr.top+cr.height/2,best=null,bs=1e9;\n  for(var j=0;j<cs.length;j++){var o=cs[j];if(o.el===c)continue;var r2=o.r,ox=r2.left+r2.width/2,oy=r2.top+r2.height/2,dx=ox-cx,dy=oy-cy,p,s;\n    if(dir==='r'){if(r2.left<cr.right-4&&dx<=4)continue;p=Math.max(0,r2.left-cr.right);s=Math.abs(dy)}\n    else if(dir==='l'){if(r2.right>cr.left+4&&dx>=-4)continue;p=Math.max(0,cr.left-r2.right);s=Math.abs(dy)}\n    else if(dir==='d'){if(r2.top<cr.bottom-4&&dy<=4)continue;p=Math.max(0,r2.top-cr.bottom);s=Math.abs(dx)}\n    else{if(r2.bottom>cr.top+4&&dy>=-4)continue;p=Math.max(0,cr.top-r2.bottom);s=Math.abs(dx)}\n    var sc=p+s*2.2;if(sc<bs){bs=sc;best=o}}\n  if(best)go(best.el);else if(dir==='u'||dir==='d'){try{scrollBy(0,dir==='d'?innerHeight*0.6:-innerHeight*0.6)}catch(e){}}}\nvar K={ArrowUp:'u',ArrowDown:'d',ArrowLeft:'l',ArrowRight:'r'};\naddEventListener('keydown',function(e){var d=K[e.key];\n  if(d){var t=cur;if(t&&(d==='l'||d==='r')&&(/^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)||t.getAttribute('role')==='slider'))return;e.preventDefault();e.stopPropagation();move(d);return}\n  if((e.key==='Enter'||e.key===' ')&&cur&&cur.isConnected){if(!/^(BUTTON|A|INPUT|SELECT|TEXTAREA)$/.test(cur.tagName)){e.preventDefault();e.stopPropagation();try{cur.click()}catch(x){}}}},true);\naddEventListener('click',function(){cache=null},true);\nwindow.__eskBack=function(){var d=dlg();if(!d)return false;try{d.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,bubbles:true,composed:true}))}catch(e){}try{if(typeof d.close==='function')d.close()}catch(e){}cache=null;cur=null;return true};\n})();";

    private boolean isTv() {
        try { UiModeManager u = (UiModeManager) getContext().getSystemService(Context.UI_MODE_SERVICE); return u != null && u.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION; } catch (Exception e) { return false; }
    }

    private static String originOf(String u) {
        try {
            Uri x = Uri.parse(u);
            if (x.getScheme() == null || x.getHost() == null) return "";
            String s = x.getScheme() + "://" + x.getHost();
            if (x.getPort() > 0) s += ":" + x.getPort();
            return s.toLowerCase();
        } catch (Exception e) { return ""; }
    }

    private boolean same(String u) { String o = originOf(u); return !o.isEmpty() && o.equals(hcOrigin); }

    private boolean isDash(String u) {
        if (!same(u)) return false;
        try { String p = Uri.parse(u).getPath(); return p == null || !p.startsWith("/auth/"); } catch (Exception e) { return false; }
    }

    private void emit(String ev, JSObject d) {
        JSObject o = d == null ? new JSObject() : d;
        o.put("ev", ev);
        try { notifyListeners("hc", o); } catch (Exception ignored) { }
    }

    private void ui(Runnable r) { main.post(r); }

    private void place() {
        if (hc == null || getActivity() == null) return;
        View web = getBridge().getWebView();
        ViewGroup root = getActivity().findViewById(android.R.id.content);
        if (web == null || root == null) return;
        int[] a = new int[2], b = new int[2];
        web.getLocationInWindow(a);
        root.getLocationInWindow(b);
        float d = web.getResources().getDisplayMetrics().density;
        int top = Math.round(topCss * d), bot = Math.round(botCss * d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, web.getWidth()), Math.max(100, web.getHeight() - top - bot));
        lp.leftMargin = a[0] - b[0];
        lp.topMargin = a[1] - b[1] + top;
        hc.setLayoutParams(lp);
    }

    private void setBack(boolean on) {
        if (getActivity() == null) return;
        if (backCb == null) {
            if (!on) return;
            backCb = new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() { back(); }
            };
            getActivity().getOnBackPressedDispatcher().addCallback(getActivity(), backCb);
        }
        backCb.setEnabled(on);
    }

    private void setShown(boolean on) {
        if (hc == null) return;
        if (on) {
            place();
            hc.setVisibility(View.VISIBLE);
            hc.onResume();
            hc.requestFocus();
        } else {
            /* Ta ned skjermtastaturet når man går ut av Home Control */
            try { ((android.view.inputmethod.InputMethodManager) getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(hc.getWindowToken(), 0); hc.clearFocus(); } catch (Exception ignored) { }
            hc.setVisibility(View.GONE);
            hc.onPause();
            try { getBridge().getWebView().requestFocus(); } catch (Exception ignored) { }
        }
        setBack(on);
    }

    private void destroyView() {
        main.removeCallbacks(killer);
        setBack(false);
        if (hc != null) {
            WebView w = hc;
            hc = null;
            try { ViewGroup p = (ViewGroup) w.getParent(); if (p != null) p.removeView(w); } catch (Exception ignored) { }
            try { w.stopLoading(); w.destroy(); } catch (Exception ignored) { }
        }
        ready = false;
    }

    private void fail(String desc, int code) {
        failed = true;
        ready = false;
        if (hc != null) { hc.setVisibility(View.GONE); setBack(false); }
        if (pendingLogout != null) { finishLogout(false); return; }
        JSObject o = new JSObject();
        o.put("desc", desc == null ? "ukjent feil" : desc);
        o.put("code", code);
        emit("error", o);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void create(String url) {
        destroyView();
        hcUrl = url;
        hcOrigin = originOf(url);
        ready = false;
        failed = false;
        final WebView w = new WebView(getActivity());
        hc = w;
        w.setBackgroundColor(Color.rgb(11, 13, 20));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !same(r.getUrl().toString());
            }

            @Override
            public void onPageStarted(WebView v, String u, Bitmap f) {
                if (v != hc) return;
                failed = false;
                if (pendingLogout == null) emit("loading", null);
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                if (v != hc || failed) return;
                if (pendingLogout != null) { doRevoke(); return; }
                ready = true;
                if (isTv()) { try { v.evaluateJavascript(NAV_JS, null); } catch (Exception ignored) { } }
                JSObject o = new JSObject();
                o.put("login", !isDash(u));
                emit("ready", o);
                if (want) setShown(true);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (v == hc && r.isForMainFrame()) fail(String.valueOf(e.getDescription()), e.getErrorCode());
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse resp) {
                if (v == hc && r.isForMainFrame() && resp.getStatusCode() >= 500)
                    fail("Home Assistant svarte med feil (HTTP " + resp.getStatusCode() + ")", resp.getStatusCode());
            }

            @Override
            public void doUpdateVisitedHistory(WebView v, String u, boolean reload) {
                if (v != hc || !ready) return;
                JSObject o = new JSObject();
                o.put("login", !isDash(u));
                emit("nav", o);
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) { r.deny(); }
        });
        w.setDownloadListener((a, b, c, d, e) -> { });
        w.setFocusable(true);
        w.setFocusableInTouchMode(true);
        w.setVisibility(View.GONE);
        ViewGroup root = getActivity().findViewById(android.R.id.content);
        root.addView(w, new FrameLayout.LayoutParams(1, 1));
        place();
        w.loadUrl(url);
    }

    private void back() {
        if (hc == null) return;
        if (isTv()) {
            final WebView w = hc;
            w.evaluateJavascript("!!(window.__eskBack&&window.__eskBack())", v -> { if (!"true".equals(v) && hc == w) backNav(); });
            return;
        }
        backNav();
    }

    private void backNav() {
        if (hc == null) return;
        try {
            WebBackForwardList l = hc.copyBackForwardList();
            int i = l.getCurrentIndex();
            if (i > 0 && hc.canGoBack()) {
                WebHistoryItem p = l.getItemAtIndex(i - 1);
                if (p != null && isDash(p.getUrl())) { hc.goBack(); return; }
            }
        } catch (Exception ignored) { }
        hideNow(false);
        emit("back", null);
    }

    private void hideNow(boolean temp) {
        want = false;
        setShown(false);
        main.removeCallbacks(killer);
        if (!temp) main.postDelayed(killer, 10 * 60 * 1000);
    }

    private static boolean okUrl(String u) { return u != null && u.matches("(?i)^https?://\\S+$"); }

    @PluginMethod
    public void show(PluginCall call) {
        final String url = call.getString("url", "");
        final int top = call.getInt("top", 0), bot = call.getInt("bottom", 0);
        if (!okUrl(url)) { JSObject r = new JSObject(); r.put("ok", false); r.put("why", "ugyldig adresse"); call.resolve(r); return; }
        ui(() -> {
            topCss = Math.max(0, Math.min(400, top));
            botCss = Math.max(0, Math.min(400, bot));
            want = true;
            main.removeCallbacks(killer);
            JSObject r = new JSObject();
            r.put("ok", true);
            if (hc == null || !url.equals(hcUrl)) { create(url); r.put("state", "loading"); }
            else if (failed) { failed = false; ready = false; hc.loadUrl(hcUrl); r.put("state", "loading"); }
            else if (ready) { setShown(true); r.put("state", "shown"); }
            else r.put("state", "loading");
            call.resolve(r);
        });
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final boolean temp = Boolean.TRUE.equals(call.getBoolean("temp", false));
        ui(() -> { hideNow(temp); call.resolve(); });
    }

    @PluginMethod
    public void top(PluginCall call) {
        final int top = call.getInt("top", 0), bot = call.getInt("bottom", 0);
        ui(() -> { topCss = Math.max(0, Math.min(400, top)); botCss = Math.max(0, Math.min(400, bot)); place(); call.resolve(); });
    }

    @PluginMethod
    public void reload(PluginCall call) {
        ui(() -> {
            want = true;
            if (hc == null) { if (!hcUrl.isEmpty()) create(hcUrl); }
            else { failed = false; ready = false; hc.setVisibility(View.GONE); hc.loadUrl(hcUrl); }
            call.resolve();
        });
    }

    @PluginMethod
    public void test(PluginCall call) {
        final String url = call.getString("url", "");
        final String o = originOf(url);
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            JSObject r = new JSObject();
            HttpURLConnection c = null;
            try {
                if (o.isEmpty()) throw new Exception("ugyldig adresse");
                c = (HttpURLConnection) new URL(o + "/manifest.json").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setUseCaches(false);
                int st = c.getResponseCode();
                r.put("ok", st >= 200 && st < 400);
                r.put("status", st);
            } catch (Exception e) {
                r.put("ok", false);
                r.put("err", String.valueOf(e.getMessage()));
            } finally {
                if (c != null) c.disconnect();
            }
            r.put("ms", System.currentTimeMillis() - t0);
            ui(() -> {
                if (hc != null && ready && o.equals(hcOrigin)) {
                    hc.evaluateJavascript("!!localStorage.getItem('hassTokens')", v -> { r.put("loggedIn", "true".equals(v)); call.resolve(r); });
                } else call.resolve(r);
            });
        }).start();
    }

    private void doRevoke() {
        if (hc == null) { finishLogout(false); return; }
        String js = "(function(){try{var t=JSON.parse(localStorage.getItem('hassTokens')||'null');if(!t||!t.refresh_token)return false;"
                + "var x=new XMLHttpRequest();x.open('POST','/auth/revoke',false);x.setRequestHeader('Content-Type','application/x-www-form-urlencoded');"
                + "x.send('token='+encodeURIComponent(t.refresh_token));return x.status>=200&&x.status<300}catch(e){return false}})()";
        hc.evaluateJavascript(js, v -> finishLogout("true".equals(v)));
    }

    private void finishLogout(boolean revoked) {
        PluginCall call = pendingLogout;
        pendingLogout = null;
        String origin = hcOrigin;
        destroyView();
        try { if (!origin.isEmpty()) WebStorage.getInstance().deleteOrigin(origin); } catch (Exception ignored) { }
        try {
            CookieManager cm = CookieManager.getInstance();
            String ck = origin.isEmpty() ? null : cm.getCookie(origin);
            if (ck != null) for (String part : ck.split(";")) {
                String n = part.split("=", 2)[0].trim();
                if (!n.isEmpty()) cm.setCookie(origin, n + "=; Max-Age=0; Path=/");
            }
            cm.flush();
        } catch (Exception ignored) { }
        hcUrl = "";
        if (call != null) { JSObject r = new JSObject(); r.put("ok", true); r.put("revoked", revoked); call.resolve(r); }
    }

    @PluginMethod
    public void logout(PluginCall call) {
        final String url = call.getString("url", "");
        ui(() -> {
            if (pendingLogout != null) { call.reject("utlogging pågår"); return; }
            pendingLogout = call;
            want = false;
            if (hc != null && ready && !hcOrigin.isEmpty()) { hideNow(true); doRevoke(); return; }
            String base = !hcUrl.isEmpty() ? hcUrl : url;
            if (!okUrl(base)) { finishLogout(false); return; }
            create(originOf(base) + "/manifest.json");
            main.postDelayed(() -> { if (pendingLogout == call) finishLogout(false); }, 10000);
        });
    }

    @Override
    protected void handleOnPause() {
        super.handleOnPause();
        if (hc != null) hc.onPause();
    }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        if (hc != null && want && hc.getVisibility() == View.VISIBLE) hc.onResume();
    }

    @Override
    protected void handleOnDestroy() {
        destroyView();
        super.handleOnDestroy();
    }
}
