package com.markoutte.textviewer;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

/** Validates and decodes a relative path without allowing it to leave the selected tree. */
final class RelativeImagePath {
    private RelativeImagePath() {}

    static String[] parse(String path) {
        if (path == null || path.isEmpty() || path.length() > 4096
                || path.startsWith("/") || path.indexOf('\\') >= 0
                || path.indexOf('?') >= 0 || path.indexOf('#') >= 0
                || path.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) return null;
        List<String> result = new ArrayList<>();
        try {
            for (String part : path.split("/", -1)) {
                String name = URLDecoder.decode(part.replace("+", "%2B"), "UTF-8");
                if (name.equals(".")) continue;
                if (name.isEmpty() || name.equals("..") || name.indexOf('/') >= 0
                        || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) return null;
                result.add(name);
            }
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            return null;
        }
        return result.isEmpty() ? null : result.toArray(new String[0]);
    }
}
