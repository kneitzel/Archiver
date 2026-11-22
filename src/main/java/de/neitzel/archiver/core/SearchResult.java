package de.neitzel.archiver.core;

import java.util.List;

public record SearchResult(String snippet, List<Place> places) {
    public record Place(int unit, int block, String label, String snippet) {
        @Override public String toString() {
            return label + " · " + snippet;
        }
    }
}
