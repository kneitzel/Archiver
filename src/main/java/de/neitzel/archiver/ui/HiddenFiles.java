package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Applies user and folder visibility expressions when choosing which archive entries to display. */
final class HiddenFiles {
    /**
     * Filters the visible inventory using effective hidden-file expressions.
     *
     * @param snapshot current catalog and folder observations
     * @param applicationExpression user-wide filename visibility expression
     * @return distinct matching values
     */
    static Set<String> entries(LocalArchive.Snapshot snapshot, String applicationExpression) {
        var patterns = new HashMap<String, List<Pattern>>();
        var global = applicationExpression.isEmpty() ? List.<Pattern>of() : List.of(Pattern.compile(applicationExpression));
        for (var folder : snapshot.folders()) {
            var inherited = folder.parent() == null ? global : patterns.get(folder.parent());
            var expression = folder.rules().hiddenFiles();
            if (expression.isEmpty()) {
                patterns.put(folder.path(), inherited);
            } else {
                var effective = new ArrayList<>(inherited);
                effective.add(Pattern.compile(expression));
                patterns.put(folder.path(), List.copyOf(effective));
            }
        }
        return snapshot.entries().stream()
                .filter(entry -> patterns.get(entry.folder()).stream()
                        .anyMatch(pattern -> pattern.matcher(entry.name()).matches()))
                .map(LocalArchive.Entry::id).collect(Collectors.toUnmodifiableSet());
    }

    /** Restricts construction to the static operations on this type. */
    private HiddenFiles() {}
}
