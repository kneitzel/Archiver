package de.neitzel.archiver.core;

import java.util.List;

/**
 * A matching passage and its navigable locations within an archived document.
 *
 * @param snippet excerpt surrounding the search match
 * @param places document locations for search matches
 */
public record SearchResult(String snippet, List<Place> places) {
    /**
     * Located search passage with reader coordinates and an excerpt for navigation.
     *
     * @param unit reader unit containing the saved location
     * @param block position within the indexed unit of the document
     * @param label human-readable label presented in the interface
     * @param snippet excerpt surrounding the search match
     */
    public record Place(int unit, int block, String label, String snippet) {
        /** {@inheritDoc} */
        @Override public String toString() {
            return label + " · " + snippet;
        }
    }
}
