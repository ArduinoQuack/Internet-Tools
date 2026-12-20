package dev.dov.internettools;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.json.JSONArray;
import org.json.JSONObject;

final class IdentityCdp {
    private static final int COMMAND_TIMEOUT_MS = 2400;
    private static final int MAX_PENDING_EVENTS = 512;
    private int appliedOverrides;
    private final String browserUserAgent;
    private final DesktopUserAgent desktop;
    private int documentTargets;
    private int hybridRequests;
    private int requestId;
    private final Supplier<IdentitySettings> settings;
    private final Connection wire;
    private final ArrayDeque<JSONObject> events = new ArrayDeque<>();
    private final Map<String, Target> targets = new HashMap<>();
    private final Map<Integer, String> pendingOverrides = new HashMap<>();
    private String route = "unknown";
    private String stage = "discover targets";

    interface Connection {
        String receive(int i) throws Exception;

        void send(String str) throws Exception;
    }

    private static final class TargetClosed extends IOException {
        private TargetClosed() {
        }
    }

    private static final class CommandRejected extends IOException {
        CommandRejected(String str) {
            super(str);
        }
    }

    private static final class Target {
        boolean hybrid;
        String mainFrame;
        final Map<String, String> nativeHeaders = new HashMap<>();
        final String parent;
        final String type;

        Target(String str, String str2) {
            this.parent = str;
            this.type = str2;
        }
    }

    IdentityCdp(Connection connection, DesktopUserAgent desktopUserAgent, Supplier<IdentitySettings> supplier, String str) {
        this.wire = connection;
        this.desktop = desktopUserAgent;
        this.settings = supplier;
        this.browserUserAgent = str;
    }

    void start() throws Exception {
        route = "page";
        try {
            JSONArray available = command(null, "Target.getTargets",
                new JSONObject().put("filter", targetFilter("tab", "page"))).getJSONArray("targetInfos");
            for (int i = 0; i < available.length(); i++) {
                if ("tab".equals(available.getJSONObject(i).optString("type"))) {
                    route = "tab";
                    break;
                }
            }
        } catch (CommandRejected ignored) {
            // Some embedders expose page auto-attach without target discovery.
        }
        if ("tab".equals(route)) {
            boolean accepted = false;
            try {
                autoAttach(null, "tab");
                accepted = true;
            } catch (CommandRejected ignored) {
            }
            if (accepted) {
                if (events.stream().anyMatch(event ->
                        "Target.attachedToTarget".equals(event.optString("method")))) return;
                command(null, "Target.setAutoAttach", new JSONObject().put("autoAttach", false)
                    .put("waitForDebuggerOnStart", false).put("flatten", true));
            }
            route = "page";
        }
        autoAttach(null, "page");
    }

    String status() {
        return "Target route: " + this.route + "\nPage sessions: " + this.documentTargets + "\nHybrid document requests: " + this.hybridRequests + "\nAccepted identity overrides: " + this.appliedOverrides;
    }

    String stage() {
        return this.stage;
    }

    boolean hasAttachedPages() {
        return this.documentTargets > 0;
    }

    boolean hasObservedHybridRequest() {
        return this.hybridRequests > 0 && this.appliedOverrides > 0;
    }

    void dispatchNext() throws Exception {
        stage = "wait for browser event";
        JSONObject event = events.isEmpty() ? new JSONObject(wire.receive(0)) : events.removeFirst();
        if (event.has("id")) {
            checkOverrideReply(event);
            return;
        }
        JSONObject params = event.optJSONObject("params");
        if (params == null) return;
        String session = event.optString("sessionId", "");
        try {
            switch (event.optString("method")) {
                case "Target.attachedToTarget":
                    attached(session, params);
                    break;
                case "Target.detachedFromTarget":
                    Target removed = targets.remove(params.getString("sessionId"));
                    if (removed != null && removed.mainFrame != null) documentTargets--;
                    break;
                case "Fetch.requestPaused":
                    continueDocument(session, params);
                    break;
                default:
                    break;
            }
        } catch (TargetClosed ignored) {
            // Closing a single tab leaves other tabs attached.
        }
    }

    private static JSONArray targetFilter(String... strArr) throws Exception {
        JSONArray jSONArray = new JSONArray();
        for (String str : strArr) {
            jSONArray.put(new JSONObject().put("type", str));
        }
        return jSONArray.put(new JSONObject().put("exclude", true));
    }

    private void autoAttach(String str, String... strArr) throws Exception {
        command(str, "Target.setAutoAttach", new JSONObject().put("autoAttach", true).put("waitForDebuggerOnStart", true).put("flatten", true).put("filter", targetFilter(strArr)));
    }

    private void attached(String str, JSONObject jSONObject) throws Exception {
        String string = jSONObject.getString("sessionId");
        JSONObject jSONObject2 = jSONObject.getJSONObject("targetInfo");
        String string2 = jSONObject2.getString("type");
        Target target = new Target(str, string2);
        this.targets.put(string, target);
        boolean zOptBoolean = jSONObject.optBoolean("waitingForDebugger");
        try {
            if ("tab".equals(string2)) {
                autoAttach(string, "page");
                Iterator<JSONObject> it = this.events.iterator();
                while (true) {
                    if (!it.hasNext()) {
                        break;
                    }
                    JSONObject next = it.next();
                    if (string.equals(next.optString("sessionId")) && "Target.attachedToTarget".equals(next.optString("method"))) {
                        it.remove();
                        attached(string, next.getJSONObject("params"));
                        break;
                    }
                }
            } else if ("iframe".equals(string2)) {
                Target target2 = this.targets.get(str);
                if (target2 != null && target2.hybrid) {
                    setIdentity(string, target, true);
                }
                attachIframes(string);
            } else if ("page".equals(string2)) {
                String strOptString = jSONObject2.optString("url");
                if (!strOptString.startsWith("chrome-extension:") && !strOptString.startsWith("devtools:")) {
                    command(string, "Fetch.enable", new JSONObject().put("patterns", new JSONArray().put(documentPattern("http://*")).put(documentPattern("https://*"))));
                    target.mainFrame = jSONObject2.getString("targetId");
                    this.documentTargets++;
                    IdentitySettings identitySettings = this.settings.get();
                    boolean z = false;
                    boolean z2 = strOptString.isEmpty() || "about:blank".equals(strOptString);
                    if (identitySettings.global == IdentitySettings.Mode.HYBRID && identitySettings.sites.isEmpty()) {
                        z = true;
                    }
                    if (identitySettings.forUrl(strOptString) == IdentitySettings.Mode.HYBRID || (z2 && z)) {
                        setIdentity(string, target, true);
                    }
                    attachIframes(string);
                }
            }
        } finally {
            if (zOptBoolean) {
                command(string, "Runtime.runIfWaitingForDebugger", new JSONObject());
            }
        }
    }

    private void attachIframes(String str) throws Exception {
        try {
            autoAttach(str, "iframe");
        } catch (CommandRejected e) {
        }
    }

    private static JSONObject documentPattern(String str) throws Exception {
        return new JSONObject().put("urlPattern", str).put("resourceType", "Document").put("requestStage", "Request");
    }

    private void setIdentity(String str, Target target, boolean z) throws Exception {
        if (target.hybrid == z) {
            return;
        }
        JSONObject jSONObjectOverride = z ? this.desktop.override() : new JSONObject().put("userAgent", "").put("platform", "");
        if (this.pendingOverrides.size() >= 512) {
            throw new IOException("Too many pending identity overrides");
        }
        int i = this.requestId + 1;
        this.requestId = i;
        this.pendingOverrides.put(Integer.valueOf(i), str);
        send(str, "Emulation.setUserAgentOverride", jSONObjectOverride, i);
        target.hybrid = z;
    }

    private void updateDescendants(String str, boolean z) throws Exception {
        for (Map.Entry<String, Target> entry : this.targets.entrySet()) {
            Target value = entry.getValue();
            if (str.equals(value.parent) && "iframe".equals(value.type)) {
                setIdentity(entry.getKey(), value, z);
                updateDescendants(entry.getKey(), z);
            }
        }
    }

    private void continueDocument(String str, JSONObject jSONObject) throws Exception {
        boolean z;
        JSONObject jSONObjectPut = new JSONObject().put("requestId", jSONObject.getString("requestId"));
        Target target = this.targets.get(str);
        boolean z2 = false;
        if (target != null) {
            JSONObject jSONObject2 = jSONObject.getJSONObject("request");
            JSONObject jSONObject3 = jSONObject2.getJSONObject("headers");
            boolean z3 = target.hybrid;
            boolean zEquals = jSONObject.optString("frameId").equals(target.mainFrame);
            if (zEquals) {
                if (jSONObject.has("redirectedRequestId")) {
                    z = z3;
                } else {
                    z = this.settings.get().forUrl(jSONObject2.getString("url")) == IdentitySettings.Mode.HYBRID;
                }
                if (!z3) {
                    rememberNativeHeaders(target, jSONObject3);
                }
                if (z != z3) {
                    setIdentity(str, target, z);
                    updateDescendants(str, z);
                    if (!z) {
                        jSONObjectPut.put("headers", restoreHeaders(target, jSONObject3));
                    }
                }
                z3 = z;
            }
            if (z3 && !this.desktop.matches(jSONObject3)) {
                jSONObjectPut.put("headers", this.desktop.applyTo(jSONObject3));
            }
            if (z3 && zEquals) {
                z2 = true;
            }
        }
        JSONObject jSONObjectCommand = command(str, "Fetch.continueRequest", jSONObjectPut);
        if (z2 && jSONObjectCommand != null) {
            this.hybridRequests++;
        }
    }

    private static void rememberNativeHeaders(Target target, JSONObject jSONObject) {
        Iterator<String> itKeys = jSONObject.keys();
        while (itKeys.hasNext()) {
            String next = itKeys.next();
            String lowerCase = next.toLowerCase(Locale.ROOT);
            if (lowerCase.startsWith("sec-ch-ua") || "user-agent".equals(lowerCase)) {
                target.nativeHeaders.put(lowerCase, jSONObject.optString(next));
            }
        }
    }

    private JSONArray restoreHeaders(Target target, JSONObject jSONObject) throws Exception {
        JSONArray jSONArray = new JSONArray();
        Iterator<String> itKeys = jSONObject.keys();
        boolean z = false;
        while (itKeys.hasNext()) {
            String next = itKeys.next();
            String lowerCase = next.toLowerCase(Locale.ROOT);
            String string = jSONObject.getString(next);
            if ("user-agent".equals(lowerCase)) {
                string = target.nativeHeaders.getOrDefault(lowerCase, this.browserUserAgent);
                z = true;
            } else if (lowerCase.startsWith("sec-ch-ua")) {
                string = target.nativeHeaders.get(lowerCase);
            }
            if (string != null && (!"user-agent".equals(lowerCase) || !string.isEmpty())) {
                DesktopUserAgent.addHeader(jSONArray, next, string);
            }
        }
        if (!z && !this.browserUserAgent.isEmpty()) {
            DesktopUserAgent.addHeader(jSONArray, "User-Agent", this.browserUserAgent);
        }
        return jSONArray;
    }

    private JSONObject command(String str, String str2, JSONObject jSONObject) throws Exception {
        this.stage = str2;
        int i = this.requestId + 1;
        this.requestId = i;
        send(str, str2, jSONObject, i);
        long jNanoTime = System.nanoTime() + 2400000000L;
        while (true) {
            long jNanoTime2 = (jNanoTime - System.nanoTime()) / 1000000;
            if (jNanoTime2 <= 0) {
                throw new IOException("Identity command timed out");
            }
            JSONObject jSONObject2 = new JSONObject(this.wire.receive((int) jNanoTime2));
            if (jSONObject2.optInt("id", -1) == i) {
                JSONObject jSONObjectOptJSONObject = jSONObject2.optJSONObject("error");
                if (jSONObjectOptJSONObject == null) {
                    return jSONObject2.getJSONObject("result");
                }
                if (targetClosed(jSONObjectOptJSONObject)) {
                    throw new TargetClosed();
                }
                if ("Fetch.continueRequest".equals(str2) && "Invalid InterceptionId.".equals(jSONObjectOptJSONObject.optString("message"))) {
                    return null;
                }
                throw new CommandRejected(str2);
            }
            if (jSONObject2.has("id")) {
                checkOverrideReply(jSONObject2);
            }
            if (jSONObject2.has("method")) {
                if (this.events.size() >= 512) {
                    throw new IOException("Too many pending identity events");
                }
                this.events.addLast(jSONObject2);
            }
        }
    }

    private void send(String str, String str2, JSONObject jSONObject, int i) throws Exception {
        JSONObject jSONObjectPut = new JSONObject().put("id", i).put("method", str2).put("params", jSONObject);
        if (str != null && !str.isEmpty()) {
            jSONObjectPut.put("sessionId", str);
        }
        this.wire.send(jSONObjectPut.toString());
    }

    private void checkOverrideReply(JSONObject jSONObject) throws IOException {
        String strRemove = this.pendingOverrides.remove(Integer.valueOf(jSONObject.optInt("id", -1)));
        if (strRemove == null) {
            return;
        }
        JSONObject jSONObjectOptJSONObject = jSONObject.optJSONObject("error");
        if (jSONObjectOptJSONObject != null) {
            if (this.targets.containsKey(strRemove) && !targetClosed(jSONObjectOptJSONObject)) {
                this.stage = "Emulation.setUserAgentOverride";
                throw new CommandRejected(this.stage);
            }
            return;
        }
        this.appliedOverrides++;
    }

    private static boolean targetClosed(JSONObject jSONObject) {
        return jSONObject.optInt("code") == -32001 || "Target closed".equals(jSONObject.optString("message"));
    }
}
