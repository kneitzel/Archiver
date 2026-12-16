package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import java.util.*;
import java.util.stream.Collectors;

/** Shared immutable lookups for the visible catalog revision.
 * @param data inventory
 * @param hidden excluded identifiers
 * @param entries active and deleted entries by ID
 * @param folders ordered direct children
 * @param tags available suggestions
 */
record CatalogView(Snapshot data, Set<String> hidden, Map<String, Entry> entries,
                   Map<String, List<Entry>> folders, List<String> tags) {
    /** Builds view data once per revision.
     * @param data inventory
     * @param filter hidden file expression
     * @return prepared lookups
     */
    static CatalogView create(Snapshot data, String filter) {
        var entries = new HashMap<String, Entry>();
        var tags = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        java.util.stream.Stream.concat(data.entries().stream(), data.deletedEntries().stream()).forEach(entry -> {
            tags.addAll(entry.tags());
            entries.put(entry.id(), entry);
        });
        var folders = data.entries().stream().sorted(Comparator.comparing(Entry::path, String.CASE_INSENSITIVE_ORDER))
                .collect(Collectors.groupingBy(Entry::folder, Collectors.toUnmodifiableList()));
        return new CatalogView(data, HiddenFiles.entries(data, filter), Map.copyOf(entries), Map.copyOf(folders), List.copyOf(tags));
    }
}
