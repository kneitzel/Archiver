package de.neitzel.archiver.ui;

import java.util.Comparator;

/** Ordering shared by the folder grid and the image viewer. */
final class FileNameOrder {
    /** Restricts construction to the static ordering operations. */
    private FileNameOrder() {}

    /**
     * Builds a text sort key for a decimal counter immediately before the last extension.
     * The significant digit count precedes the digits so text comparison orders even counters
     * larger than a long by magnitude. Equal numbers prefer the shorter original spelling.
     * The original path remains available for display, filtering and file operations.
     *
     * @param path file name or displayed relative path
     * @return sortable text, unchanged when there is no counter
     */
    static String counterKey(String path) {
        int dot = path.lastIndexOf('.');
        if (dot <= path.lastIndexOf('/') || dot == path.length() - 1) return path;
        int start = dot;
        while (start > 0 && path.charAt(start - 1) >= '0' && path.charAt(start - 1) <= '9') start--;
        if (start == dot) return path;
        int first = start;
        while (first < dot - 1 && path.charAt(first) == '0') first++;
        String digits = path.substring(first, dot);
        // A run of ones followed by zero encodes the length in lexicographic order.
        return path.substring(0, start) + "0" + "1".repeat(digits.length()) + "0" + digits
                + path.substring(dot) + '\0' + "0".repeat(first - start);
    }

    /**
     * Orders gallery file names with a deterministic fallback for case variants.
     *
     * @param numeric whether to recognize decimal counters
     * @return ascending filename order
     */
    static Comparator<String> names(boolean numeric) {
        Comparator<String> order = numeric ? Comparator.comparing(FileNameOrder::counterKey, String.CASE_INSENSITIVE_ORDER)
                : String.CASE_INSENSITIVE_ORDER;
        return order.thenComparing(Comparator.naturalOrder());
    }
}
