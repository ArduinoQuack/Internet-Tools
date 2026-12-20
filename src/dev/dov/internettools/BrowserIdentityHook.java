package dev.dov.internettools;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import dev.dov.internettools.IdentityCdp;
import dev.dov.internettools.IdentitySettings;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.WeakHashMap;
import org.json.JSONObject;

final class BrowserIdentityHook {
    private static final String TERRACE = "com.sec.terrace.Terrace";
    private static final String VERSION = "org.chromium.base.version_info.VersionInfo";
    private Session active;
    private volatile boolean browserReady;
    private volatile Context context;
    private long lastFailure;
    private final ClassLoader loader;
    private final WeakHashMap<Object, Boolean> nativeDefaults = new WeakHashMap<>();
    private static final Uri STATUS = Uri.parse("content://dev.dov.internettools.status");
    private static final long[] STARTUP_DELAYS_MS = {0, 650, 1700};

    BrowserIdentityHook(Hook hook, ClassLoader classLoader) {
        this.loader = classLoader;
        hook.hook(classLoader, TERRACE, "loadUrl", new XC_MethodHook() {
            protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    if (methodHookParam.args.length == 1 && methodHookParam.args[0] != null) {
                        Object obj = methodHookParam.args[0];
                        int iNativeOption = BrowserIdentityHook.this.nativeOption(methodHookParam.thisObject, (String) XposedHelpers.callMethod(obj, "getUrl", new Object[0]));
                        if (iNativeOption != 0) {
                            XposedHelpers.callMethod(obj, "setOverrideUserAgent", new Object[]{Integer.valueOf(iNativeOption)});
                        }
                    }
                } catch (LinkageError | RuntimeException | XposedHelpers.ClassNotFoundError e) {
                }
            }
        });
        XC_MethodHook xC_MethodHook = new XC_MethodHook() {
            protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    BrowserIdentityHook.this.nativeOption(methodHookParam.thisObject, (String) XposedHelpers.callMethod(methodHookParam.thisObject, "getUrl", new Object[0]));
                } catch (LinkageError | RuntimeException | XposedHelpers.ClassNotFoundError e) {
                }
            }
        };
        hook.hook(classLoader, TERRACE, "reload", xC_MethodHook);
        hook.hook(classLoader, TERRACE, "reloadOriginalRequestUrl", xC_MethodHook);
    }

        public int nativeOption(Object obj, String str) {
        boolean zBooleanValue;
        if (IdentitySettings.host(str) == null) {
            return 0;
        }
        if (!this.browserReady) {
            onBrowserReady();
        }
        IdentitySettings identitySettings = BrowserSettings.identity;
        if (identitySettings.hasHybrid()) {
            startIfNeeded(false);
        }
        synchronized (this.nativeDefaults) {
            boolean zControlsNativeMode = identitySettings.controlsNativeMode(str);
            if (identitySettings.forUrl(str) == IdentitySettings.Mode.HYBRID && !isHybridReady()) {
                zControlsNativeMode = false;
            }
            Boolean bool = this.nativeDefaults.get(obj);
            if (!zControlsNativeMode && bool == null) {
                return 0;
            }
            boolean zEquals = Boolean.TRUE.equals(XposedHelpers.callMethod(obj, "getUseDesktopUserAgent", new Object[0]));
            if (zControlsNativeMode) {
                zBooleanValue = identitySettings.forUrl(str) == IdentitySettings.Mode.DESKTOP;
            } else {
                zBooleanValue = bool.booleanValue();
            }
            if (zEquals != zBooleanValue) {
                XposedHelpers.callMethod(obj, "setUseDesktopUserAgent", new Object[]{Boolean.valueOf(zBooleanValue), false});
            }
            if (zControlsNativeMode && bool == null) {
                this.nativeDefaults.put(obj, Boolean.valueOf(zEquals));
            }
            if (!zControlsNativeMode) {
                this.nativeDefaults.remove(obj);
            }
            return zBooleanValue ? 2 : 1;
        }
    }

    void attach(Context context) {
        this.context = context;
    }

    void onBrowserReady() {
        this.browserReady = true;
        Context context = this.context;
        if (context != null) {
            BrowserSettings.refresh(context);
        }
        settingsChanged();
    }

    synchronized boolean isHybridReady() {
        return active != null && active.ready;
    }

    synchronized void settingsChanged() {
        if (BrowserSettings.identity.hasHybrid()) {
            startIfNeeded(true);
        } else {
            Session session = this.active;
            this.active = null;
            if (session != null) {
                session.close();
            }
            report("idle", "Hybrid identity is off");
        }
    }

    private synchronized void startIfNeeded(boolean z) {
        if (this.browserReady && BrowserSettings.identity.hasHybrid() && this.active == null) {
            if (z || this.lastFailure == 0 || SystemClock.elapsedRealtime() - this.lastFailure >= 5000) {
                this.active = new Session();
                Thread thread = new Thread(this.active, "InternetTools-identity");
                thread.setDaemon(true);
                thread.start();
            }
        }
    }

        public void report(String str, String str2) {
        Context context = this.context;
        if (context == null) {
            return;
        }
        Log.i("InternetToolsIdentity", str + " · " + str2.replace('\n', ' '));
        try {
            Bundle bundle = new Bundle();
            bundle.putString("state", str);
            bundle.putString("detail", str2);
            context.getContentResolver().call(STATUS, "browserIdentity", (String) null, bundle);
        } catch (RuntimeException e) {
        }
    }

        final class Session implements Runnable {
        private volatile boolean cancelled;
        private IdentityCdp cdp;
        private String lastState;
        private String phase;
        volatile boolean ready;
        private LocalSocket socket;

        private Session() {
        }

        private synchronized LocalSocket open() throws IOException {
            LocalSocket localSocket;
            if (this.cancelled) {
                throw new IOException("Identity session closed");
            }
            localSocket = new LocalSocket();
            this.socket = localSocket;
            return localSocket;
        }

        private DevtoolsWire connect(String str, boolean z) throws Exception {
            LocalSocket localSocketOpen = open();
            localSocketOpen.connect(new LocalSocketAddress("Terrace_devtools_remote", LocalSocketAddress.Namespace.ABSTRACT));
            localSocketOpen.setSoTimeout(2400);
            DevtoolsWire devtoolsWire = new DevtoolsWire(new BufferedInputStream(localSocketOpen.getInputStream()), localSocketOpen.getOutputStream());
            devtoolsWire.http(str, z);
            return devtoolsWire;
        }

        private void serve() throws Exception {
            final LocalSocket localSocket;
            String str;
            this.phase = "read Chromium version";
            DesktopUserAgent desktopUserAgent = new DesktopUserAgent((String) XposedHelpers.callStaticMethod(XposedHelpers.findClass(BrowserIdentityHook.VERSION, BrowserIdentityHook.this.loader), "getProductVersion", new Object[0]));
            this.phase = "connect to Samsung Internet";
            DevtoolsWire devtoolsWireConnect = connect("/json/version", false);
            Map<String, String> mapHeaders = devtoolsWireConnect.headers();
            this.phase = "read browser endpoint";
            if (!mapHeaders.getOrDefault(":status", "").contains(" 200 ")) {
                throw new IOException("Browser endpoint rejected");
            }
            JSONObject jSONObject = new JSONObject(devtoolsWireConnect.body(mapHeaders));
            disposeSocket();
            String rawPath = new URI(jSONObject.getString("webSocketDebuggerUrl")).getRawPath();
            if (rawPath == null || !rawPath.matches("/devtools/browser(?:/[A-Za-z0-9_-]{1,100})?")) {
                throw new IOException("Unsupported browser endpoint");
            }
            this.phase = "open browser session";
            final DevtoolsWire devtoolsWireConnect2 = connect(rawPath, true);
            devtoolsWireConnect2.upgradeAccepted(devtoolsWireConnect2.headers());
            synchronized (this) {
                localSocket = this.socket;
            }
            if (localSocket == null) {
                return;
            }
            this.cdp = new IdentityCdp(new IdentityCdp.Connection() {

                @Override // dev.dov.internettools.IdentityCdp.Connection
                public void send(String str2) throws IOException {
                    devtoolsWireConnect2.send(str2);
                }

                @Override // dev.dov.internettools.IdentityCdp.Connection
                public String receive(int i) throws IOException {
                    localSocket.setSoTimeout(i);
                    return devtoolsWireConnect2.receive();
                }
            }, desktopUserAgent, () -> BrowserSettings.identity, jSONObject.optString("User-Agent"));
            this.cdp.start();
            update("waiting for a page");
            while (!this.cancelled) {
                this.cdp.dispatchNext();
                this.ready = this.cdp.hasAttachedPages();
                if (this.ready) {
                    str = this.cdp.hasObservedHybridRequest() ? "connected" : "waiting for a request";
                } else {
                    str = "waiting for a page";
                }
                update(str);
            }
        }

        private void update(String str) {
            if (str.equals(this.lastState)) {
                return;
            }
            this.lastState = str;
            synchronized (BrowserIdentityHook.this) {
                if (BrowserIdentityHook.this.active == this) {
                    BrowserIdentityHook.this.report(str, this.cdp.status());
                }
            }
        }

        @Override public void run() {
            String detail = "";
            try {
                for (long delay : STARTUP_DELAYS_MS) {
                    if (cancelled) return;
                    if (delay != 0) Thread.sleep(delay);
                    if (cancelled) return;
                    try {
                        serve();
                        return;
                    } catch (Exception | LinkageError | XposedHelpers.ClassNotFoundError e) {
                        detail = (cdp == null ? phase : cdp.stage()) + " · " + e.getClass().getSimpleName()
                            + (cdp == null ? "" : "\n" + cdp.status());
                        ready = false;
                        disposeSocket();
                        if (cdp != null) break;
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                close();
                synchronized (BrowserIdentityHook.this) {
                    if (active == this) {
                        active = null;
                        lastFailure = SystemClock.elapsedRealtime();
                        report("unavailable", detail);
                    }
                }
            }
        }

        synchronized void close() {
            this.cancelled = true;
            this.ready = false;
            disposeSocket();
        }

        private synchronized void disposeSocket() {
            if (this.socket == null) {
                return;
            }
            try {
                this.socket.shutdownInput();
            } catch (IOException e) {
            }
            try {
                this.socket.close();
            } catch (IOException e2) {
            }
            this.socket = null;
        }
    }
}
