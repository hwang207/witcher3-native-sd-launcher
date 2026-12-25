package dev.custom.witcher3nativesdlauncher;

public final class StoragePathResolver {

    private StoragePathResolver() {}

    public static String resolveTreeDocId(String docId) {
        if (docId == null || docId.isEmpty()) {
            return null;
        }
        if (docId.startsWith("raw:")) {
            return trimTrailingSlash(docId.substring(4));
        }
        int colon = docId.indexOf(':');
        if (colon < 0) {
            return null;
        }
        String volume = docId.substring(0, colon);
        String rel = docId.substring(colon + 1);
        while (rel.startsWith("/")) {
            rel = rel.substring(1);
        }

        String root;
        if ("primary".equalsIgnoreCase(volume)) {
            root = "/storage/emulated/0";
        } else if ("home".equalsIgnoreCase(volume)) {
            root = "/storage/emulated/0/Documents";
        } else {
            root = "/storage/" + volume;
        }

        if (rel.isEmpty()) {
            return root;
        }
        return trimTrailingSlash(root + "/" + rel);
    }

    public static String defaultDataRootForNspPath(String nspPath) {
        if (nspPath == null || nspPath.isEmpty()) {
            return "/storage/emulated/0/W3Data";
        }
        String p = nspPath.replace('\\', '/');
        if (p.startsWith("/storage/emulated/")) {
            int start = "/storage/emulated/".length();
            int slash = p.indexOf('/', start);
            String user = (slash >= 0) ? p.substring(start, slash) : p.substring(start);
            if (!user.isEmpty() && isSafeSegment(user)) {
                return "/storage/emulated/" + user + "/W3Data";
            }
            return "/storage/emulated/0/W3Data";
        }
        if (p.startsWith("/storage/")) {
            int start = "/storage/".length();
            int slash = p.indexOf('/', start);
            String vol = (slash >= 0) ? p.substring(start, slash) : p.substring(start);
            if (!vol.isEmpty() && isSafeSegment(vol)) {
                return "/storage/" + vol + "/W3Data";
            }
        }
        String cleaned = p.replaceAll("[\\s,]+", "");
        cleaned = trimTrailingSlash(cleaned);
        if (cleaned.startsWith("/")) {
            return cleaned + "/W3Data";
        }
        return "/storage/emulated/0/W3Data";
    }

    public static boolean isValidDataRootPath(String path) {
        if (path == null || path.isEmpty() || !path.startsWith("/")) {
            return false;
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (Character.isWhitespace(c) || c == ',') {
                return false;
            }
        }
        return true;
    }

    private static boolean isSafeSegment(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == ',') {
                return false;
            }
        }
        return true;
    }

    private static String trimTrailingSlash(String s) {
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
