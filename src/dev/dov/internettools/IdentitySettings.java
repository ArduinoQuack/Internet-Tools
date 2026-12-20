package dev.dov.internettools;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONException;
import org.json.JSONObject;

final class IdentitySettings {
    static final IdentitySettings DEFAULT = new IdentitySettings(null, null);
    static final String GLOBAL = "browser_identity";
    static final int MAX_SITES = 200;
    static final String SITES = "browser_identity_sites";
    final Mode global;
    final Map<String, Mode> sites;

    enum Mode {
        MOBILE("Default Mobile"),
        HYBRID("Desktop Identity + Mobile Layout"),
        DESKTOP("Full Desktop Mode");

        final String label;

        Mode(String str) {
            this.label = str;
        }

        static Mode parse(String str, Mode mode) {
            for (Mode mode2 : values()) {
                if (mode2.name().equals(str)) {
                    return mode2;
                }
            }
            return mode;
        }
    }

    IdentitySettings(String str, String str2) {
        this.global = Mode.parse(str, Mode.MOBILE);
        TreeMap<String, Mode> treeMap = new TreeMap<>();
        try {
            JSONObject jSONObject = new JSONObject(str2 == null ? "{}" : str2);
            Iterator<String> itKeys = jSONObject.keys();
            while (itKeys.hasNext() && treeMap.size() < 200) {
                String next = itKeys.next();
                Mode mode = Mode.parse(jSONObject.optString(next), null);
                if (mode != null && next.equals(host("https://" + next))) {
                    treeMap.put(next, mode);
                }
            }
        } catch (JSONException e) {
        }
        this.sites = Collections.unmodifiableMap(treeMap);
    }

    Mode forUrl(String str) {
        String strHost = host(str);
        return strHost == null ? Mode.MOBILE : this.sites.getOrDefault(strHost, this.global);
    }

    boolean controlsNativeMode(String str) {
        String strHost = host(str);
        return strHost != null && (this.global != Mode.MOBILE || this.sites.containsKey(strHost));
    }

    boolean hasHybrid() {
        return this.global == Mode.HYBRID || this.sites.containsValue(Mode.HYBRID);
    }

    JSONObject withRule(String str, Mode mode) {
        Map<String, String> treeMap = new TreeMap<>();
        sites.forEach((site, value) -> treeMap.put(site, value.name()));
        if (mode == null) {
            treeMap.remove(str);
        } else if (this.sites.containsKey(str) || this.sites.size() < 200) {
            treeMap.put(str, mode.name());
        } else {
            throw new IllegalArgumentException("Too many website rules");
        }
        return new JSONObject(treeMap);
    }

    static String enteredHost(String str) {
        String strTrim = str.trim();
        if (!strTrim.contains("://")) {
            strTrim = "https://" + strTrim;
        }
        return host(strTrim);
    }

    static String host(String str) {
        String rawAuthority;
        if (str == null || str.length() > 65536) {
            return null;
        }
        try {
            URI uri = new URI(str);
            String scheme = uri.getScheme();
            if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) && (rawAuthority = uri.getRawAuthority()) != null && !rawAuthority.contains("@")) {
                String host = uri.getHost();
                if (host == null) {
                    if (!rawAuthority.matches("[^%:@]+(?::[0-9]{1,5})?")) {
                        return null;
                    }
                    host = rawAuthority.split(":", 2)[0];
                }
                if (host.startsWith("[") && host.endsWith("]")) {
                    if (host.matches("\\[[0-9a-fA-F:.]+\\]")) {
                        return host.toLowerCase(Locale.ROOT);
                    }
                    return null;
                }
                String lowerCase = IDN.toASCII(host, 2).toLowerCase(Locale.ROOT);
                if (lowerCase.endsWith(".")) {
                    lowerCase = lowerCase.substring(0, lowerCase.length() - 1);
                }
                if (lowerCase.isEmpty() || lowerCase.length() > 253) {
                    return null;
                }
                return lowerCase;
            }
            return null;
        } catch (IllegalArgumentException | URISyntaxException e) {
            return null;
        }
    }
}
