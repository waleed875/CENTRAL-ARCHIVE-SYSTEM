package com.centralArchiveSystem.Archive.import_.package_.export.export;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class ExportFileName {
    private static final Pattern INVALID = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern WINDOWS_DEVICE = Pattern.compile(
            "(?i)^(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³]) *(?:\\..*)?$");
    private static final int MAX_BYTES = 255;

    private ExportFileName() {}

    static String leaf(String original) {
        String name = INVALID.matcher(original == null ? "" : original).replaceAll("_")
                .replaceFirst("[. ]+$", "");
        name = fit(name, MAX_BYTES).replaceFirst("[. ]+$", "");
        if (name.isBlank()) return "document";
        if (WINDOWS_DEVICE.matcher(name).matches()) return "_" + fit(name, MAX_BYTES - 1);
        return name;
    }

    private static String fit(String name, int budget) {
        if (bytes(name) <= budget) return name;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            String extension = name.substring(dot);
            int stemBudget = budget - bytes(extension);
            if (stemBudget >= 4) return prefix(name.substring(0, dot), stemBudget) + extension;
        }
        return prefix(name, budget);
    }

    static String withSuffix(String base, String suffix) {
        // Leave space for both the project title and its distinguishing reference.
        String ending = bytes(suffix) > 96 ? prefix(suffix, 95) + ")" : suffix;
        return prefix(base, MAX_BYTES - bytes(ending)) + ending;
    }

    static String comparisonKey(String name) {
        return Normalizer.normalize(name.toUpperCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    private static int bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String prefix(String value, int budget) {
        int end = 0;
        while (end < value.length()) {
            int next = value.offsetByCodePoints(end, 1);
            int size = bytes(value.substring(end, next));
            if (size > budget) break;
            budget -= size;
            end = next;
        }
        return value.substring(0, end);
    }
}
