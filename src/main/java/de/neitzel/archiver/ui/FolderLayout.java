package de.neitzel.archiver.ui;

import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.DataGridColumn;
import de.neitzel.grid.ColumnWidth;
import de.neitzel.grid.GridQuery;
import de.neitzel.grid.GridSetup;
import de.neitzel.grid.GroupingSetup;
import de.neitzel.grid.PageRequest;
import de.neitzel.grid.SortKey;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The part of a grid setup shared by folders and profiles.
 *
 * @param columns ordered grid column definitions
 * @param sort requested sorting of grid rows
 * @param pageSize maximum number of grid rows per page
 * @param grouping grid column used to group related rows
 */
record FolderLayout(List<Column> columns, List<SortKey> sort, Integer pageSize, List<String> grouping) {
    /** Metadata columns used by folder layout. */
    static final Set<String> METADATA_COLUMNS = Set.of(
            "mailSubject", "mailFrom", "mailTo", "mailCc", "mailSent",
            "bookTitle", "bookAuthors", "bookPublisher", "bookLanguage");

    /**
     * Persisted grid column identity, type, sizing and visibility.
     *
     * @param id identifier used to look up the corresponding record
     * @param type type name or format discriminator
     * @param width requested display width
     * @param visible whether to show the column or item
     * @param attribute source attribute represented by the grid column
     */
    record Column(String id, String type, Double width, boolean visible, String attribute) {
        /**
         * Applies a saved column presentation to the current column definition.
         *
         * @param definition column or layout definition to resolve
         * @return updated column definition
         */
        Column forDefinition(Column definition) {
            return new Column(definition.id(), type, width, visible, definition.attribute());
        }

        /**
         * Resolves the source attribute of a saved column, defaulting to its identifier.
         *
         * @return source attribute name, defaulting to the column identifier
         */
        String source() { return attribute == null ? id : attribute; }
        /**
         * Copies the column definition with the requested visibility.
         *
         * @param value whether to apply the requested option
         * @return updated column definition
         */
        Column visible(boolean value) { return new Column(id, type, width, value, attribute); }
    }

    /**
     * Resolves a grid column's model attribute with a fallback to the column identifier.
     *
     * @param column column definition to inspect or update
     * @return resolved model attribute for this grid column
     */
    static String attribute(DataGridColumn column) {
        return column.getAttribute() == null ? column.getId() : column.getAttribute();
    }

    /**
     * Captures the folder layout state with a defensive copy of the supplied collection.
     *
     * @param columns ordered grid column definitions
     * @param sort requested sorting of grid rows
     * @param pageSize maximum number of grid rows per page
     * @param grouping grid column used to group related rows
     */
    FolderLayout {
        columns = List.copyOf(columns);
        sort = List.copyOf(sort);
        grouping = List.copyOf(grouping);
    }

    /**
     * Snapshots the grid setup into an archive folder layout.
     *
     * @param grid DataGrid whose presentation or selection is accessed
     * @return column presentation and query layout to apply
     */
    static FolderLayout capture(DataGrid<?, ?> grid) {
        var setup = grid.snapshotSetup();
        var sources = grid.getColumns().stream().collect(Collectors.toMap(DataGridColumn::getId, FolderLayout::attribute));
        return new FolderLayout(setup.columns().stream().map(column -> new Column(
                column.id(), column.type(),
                column.width() instanceof ColumnWidth.Explicit width ? width.value() : null,
                grid.isColumnVisible(column.id()), column.id().equals(sources.get(column.id())) ? null : sources.get(column.id()))).toList(),
                setup.sort(), pageSize(setup.page()), setup.grouping().columns());
    }

    /**
     * Builds a mail-oriented layout using the selected address column.
     *
     * @param addressColumn source attribute chosen for the sender or recipient column
     * @return a mail-oriented layout using the selected address column
     */
    FolderLayout mailProfile(String addressColumn) {
        var leading = List.of("path", "mailSubject", addressColumn, "mailCc", "mailSent").stream()
                .map(this::idForSource).filter(Objects::nonNull).toList();
        var byId = columns.stream().collect(Collectors.toMap(Column::id, column -> column));
        var ordered = Stream.concat(leading.stream().filter(byId::containsKey).map(id -> byId.get(id).visible(true)),
                columns.stream().filter(column -> !leading.contains(column.id()))
                        .map(column -> column.source().equals("snippet") ? column.visible(false) : column)).toList();
        return new FolderLayout(ordered, sort, pageSize, grouping);
    }

    /**
     * Resolves the displayed column ID that represents the source attribute.
     *
     * @param source serialized source identifier or input text
     * @return input location, object or synchronization source
     */
    String idForSource(String source) {
        var matches = columns.stream().filter(column -> column.source().equals(source)).map(Column::id).toList();
        if (matches.contains(source)) return source;
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    /**
     * Merges new default columns into a previously saved layout.
     *
     * @param defaults fallback settings when no user override exists
     * @return column presentation and query layout to apply
     */
    FolderLayout withMissingColumns(FolderLayout defaults) {
        var definitions = defaults.columns.stream().collect(Collectors.toMap(Column::id, column -> column));
        var savedIds = columns.stream().map(Column::id).collect(Collectors.toSet());
        var candidates = new HashMap<String, String>();
        for (var saved : columns) {
            if (definitions.containsKey(saved.id())) continue;
            var id = defaults.idForSource(saved.source());
            if (id != null && !savedIds.contains(id)) candidates.put(saved.id(), id);
        }
        // An old profile can contain several columns for the same attribute. Only migrate unique matches.
        var counts = candidates.values().stream().collect(Collectors.groupingBy(id -> id, Collectors.counting()));
        candidates.values().removeIf(id -> counts.get(id) != 1);
        var resolved = columns.stream().map(column -> {
            var definition = definitions.get(candidates.getOrDefault(column.id(), column.id()));
            return definition == null ? column : column.forDefinition(definition);
        }).toList();
        var known = resolved.stream().map(Column::id).collect(Collectors.toSet());
        var added = defaults.columns.stream().filter(column -> !known.contains(column.id())).toList();
        if (added.isEmpty() && resolved.equals(columns)) return this;
        return new FolderLayout(Stream.concat(resolved.stream(), added.stream()).toList(),
                sort.stream().map(key -> new SortKey(candidates.getOrDefault(key.columnId(), key.columnId()), key.direction())).toList(),
                pageSize, grouping.stream().map(id -> candidates.getOrDefault(id, id)).toList());
    }

    /**
     * Checks whether sorting and pagination match the active query.
     *
     * @param query search expression or prepared query
     * @return true when sorting and pagination match the active query
     */
    boolean matchesQueryLayout(GridQuery query) {
        return query == null || sort.equals(query.sort()) && Objects.equals(pageSize, pageSize(query.page()));
    }

    /**
     * Extracts the page size when the request uses pagination.
     *
     * @param page page being requested or displayed
     * @return requested row limit, or null for an unpaged query
     */
    private static Integer pageSize(PageRequest page) {
        return page instanceof PageRequest.Paged paged ? paged.pageSize() : null;
    }

    /**
     * Translates the saved folder layout into a DataGrid configuration.
     *
     * @param current state or entry presently selected
     * @return column and query presentation to restore
     */
    GridSetup setupFor(GridSetup current) {
        var savedColumns = columns.stream().map(column -> new GridSetup.ColumnState(column.id(), column.type(),
                column.width() == null ? new ColumnWidth.Default() : new ColumnWidth.Explicit(column.width())));
        var addedColumns = current.columns().stream()
                .filter(column -> columns.stream().noneMatch(saved -> saved.id().equals(column.id())))
                .map(column -> new GridSetup.ColumnState(column.id(), column.type(), new ColumnWidth.Default()));
        return new GridSetup(current.formatVersion(), current.definitionId(), current.definitionVersion(),
                Stream.concat(savedColumns, addedColumns).toList(), sort, current.filters(),
                pageSize == null ? new PageRequest.All() : new PageRequest.Paged(0, pageSize),
                new GroupingSetup(grouping, List.of()));
    }

    /**
     * Applies the saved visibility of each column to the live grid.
     *
     * @param grid DataGrid whose presentation or selection is accessed
     */
    void applyVisibility(DataGrid<?, ?> grid) {
        for (var column : grid.getColumns()) {
            grid.setColumnVisible(column.getId(), columns.stream()
                    .filter(saved -> saved.id().equals(column.getId())).findFirst().map(Column::visible)
                    .orElse(!METADATA_COLUMNS.contains(attribute(column))));
        }
    }
}
