package dev.dov.internettools;

import java.util.Iterator;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class DesktopUserAgent {
    private static final String NAVIGATOR_PLATFORM = "Linux x86_64";
    private static final String PLATFORM = "Linux";
    private final String brands;
    private final String fullBrands;
    private final JSONObject metadata;
    private final String userAgent;

    DesktopUserAgent(String str) throws JSONException {
        if (str == null || !str.matches("[1-9][0-9]{1,3}(\\.[0-9]{1,6}){3}")) {
            throw new IllegalArgumentException("Unknown Chromium version");
        }
        String strSubstring = str.substring(0, str.indexOf(46));
        int i = Integer.parseInt(strSubstring);
        this.userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + strSubstring + ".0.0.0 Safari/537.36";
        String str2 = "Not" + " (:-./);=?_".charAt(i % 11) + "A" + " (:-./);=?_".charAt((i + 1) % 11) + "Brand";
        String str3 = new String[]{"8", "99", "24"}[i % 3];
        JSONArray jSONArrayBrandList = brandList(i, str2, str3, strSubstring);
        JSONArray jSONArrayBrandList2 = brandList(i, str2, str3 + ".0.0.0", str);
        this.brands = serializeBrands(jSONArrayBrandList);
        this.fullBrands = serializeBrands(jSONArrayBrandList2);
        this.metadata = new JSONObject().put("brands", jSONArrayBrandList).put("fullVersionList", jSONArrayBrandList2).put("fullVersion", str).put("platform", PLATFORM).put("platformVersion", "").put("architecture", "x86").put("bitness", "64").put("model", "").put("mobile", false).put("wow64", false).put("formFactors", new JSONArray().put("Desktop"));
    }

    JSONObject override() throws JSONException {
        return new JSONObject().put("userAgent", this.userAgent).put("platform", NAVIGATOR_PLATFORM).put("userAgentMetadata", this.metadata);
    }

    private static JSONArray brandList(int i, String str, String str2, String str3) throws JSONException {
        JSONObject jSONObjectPut = new JSONObject().put("brand", "Chromium").put("version", str3);
        JSONObject jSONObjectPut2 = new JSONObject().put("brand", str).put("version", str2);
        return i % 2 == 0 ? new JSONArray().put(jSONObjectPut2).put(jSONObjectPut) : new JSONArray().put(jSONObjectPut).put(jSONObjectPut2);
    }

    private static String serializeBrands(JSONArray jSONArray) throws JSONException {
        return serializeBrand(jSONArray.getJSONObject(0)) + ", " + serializeBrand(jSONArray.getJSONObject(1));
    }

    private static String serializeBrand(JSONObject jSONObject) throws JSONException {
        return JSONObject.quote(jSONObject.getString("brand")) + ";v=" + JSONObject.quote(jSONObject.getString("version"));
    }

    boolean matches(JSONObject jSONObject) throws JSONException {
        Iterator<String> itKeys = jSONObject.keys();
        boolean z = false;
        while (itKeys.hasNext()) {
            String next = itKeys.next();
            String lowerCase = next.toLowerCase(Locale.ROOT);
            String string = jSONObject.getString(next);
            if (lowerCase.equals("user-agent")) {
                z = true;
            }
            if (!string.equals(headerValue(lowerCase, string))) {
                return false;
            }
        }
        return z;
    }

    JSONArray applyTo(JSONObject jSONObject) throws JSONException {
        JSONArray jSONArray = new JSONArray();
        Iterator<String> itKeys = jSONObject.keys();
        boolean z = false;
        while (itKeys.hasNext()) {
            String next = itKeys.next();
            String lowerCase = next.toLowerCase(Locale.ROOT);
            if (lowerCase.equals("user-agent")) {
                z = true;
            }
            addHeader(jSONArray, next, headerValue(lowerCase, jSONObject.getString(next)));
        }
        if (!z) {
            addHeader(jSONArray, "User-Agent", this.userAgent);
        }
        return jSONArray;
    }

    private String headerValue(String key, String original) throws JSONException {
        switch (key) {
            case "user-agent": return userAgent;
            case "sec-ch-ua": return brands;
            case "sec-ch-ua-mobile": return "?0";
            case "sec-ch-ua-platform": return JSONObject.quote(PLATFORM);
            case "sec-ch-ua-full-version-list": return fullBrands;
            case "sec-ch-ua-full-version": return JSONObject.quote(metadata.getString("fullVersion"));
            case "sec-ch-ua-platform-version":
            case "sec-ch-ua-model": return "\"\"";
            case "sec-ch-ua-arch": return "\"x86\"";
            case "sec-ch-ua-bitness": return "\"64\"";
            case "sec-ch-ua-wow64": return "?0";
            case "sec-ch-ua-form-factors": return "\"Desktop\"";
            default: return original;
        }
    }

    static void addHeader(JSONArray jSONArray, String str, String str2) throws JSONException {
        jSONArray.put(new JSONObject().put("name", str).put("value", str2));
    }
}
