package dev.dov.internettools;

final class SummaryScript {
    private SummaryScript() {
    }

    static String allowPaidMetadata(String str) {
        int iIndexOf;
        int iIndexOf2 = str.indexOf("function SiTextIsPayWallPage() {");
        if (iIndexOf2 < 0) {
            return str;
        }
        int iIndexOf3 = str.indexOf("function SiTextIsRobotsIndexBlocked() {", iIndexOf2);
        int iIndexOf4 = str.indexOf("// schema.org paywall", iIndexOf2);
        if (iIndexOf4 < 0 || iIndexOf3 < 0 || iIndexOf4 >= iIndexOf3 || (iIndexOf = str.indexOf("const hostname = document.location.hostname;", iIndexOf4)) < 0 || iIndexOf >= iIndexOf3) {
            return str;
        }
        String strSubstring = str.substring(iIndexOf4, iIndexOf);
        if (!strSubstring.contains("isAccessibleForFree") || strSubstring.contains("paywallSelectors") || !str.substring(iIndexOf, iIndexOf3).contains("return paywallElement")) {
            return str;
        }
        return str.substring(0, iIndexOf4) + str.substring(iIndexOf);
    }
}
