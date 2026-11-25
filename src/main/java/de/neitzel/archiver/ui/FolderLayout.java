package de.neitzel.archiver.ui;

import de.neitzel.fx.view.DataGrid;
import de.neitzel.grid.ColumnWidth;
import de.neitzel.grid.GridQuery;
import de.neitzel.grid.GridSetup;
import de.neitzel.grid.GroupingSetup;
import de.neitzel.grid.PageRequest;
import de.neitzel.grid.SortKey;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** The part of a grid setup shared by folders and profiles. */
record FolderLayout(List<Column> columns, List<SortKey> sort, Integer pageSize, List<String> grouping) {
    static final Set<String> METADATA_COLUMNS = Set.of(
            "mailSubject", "mailFrom", "mailTo", "mailCc", "mailSent",
            "bookTitle", "bookAuthors", "bookPublisher", "bookLanguage");

    record Column(String id, String type, Double width, boolean visible) {
        Column visible(boolean value) { return new Column(id, type, width, value); }
    }

    FolderLayout {
        columns = List.copyOf(columns);
        sort = List.copyOf(sort);
        grouping = List.copyOf(grouping);
    }

    static FolderLayout capture(DataGrid<?, ?> grid) {
        var setup = grid.snapshotSetup();
        return new FolderLayout(setup.columns().stream().map(column -> new Column(
                column.id(), column.type(),
                column.width() instanceof ColumnWidth.Explicit width ? width.value() : null,
                grid.isColumnVisible(column.id()))).toList(),
                setup.sort(), pageSize(setup.page()), setup.grouping().columns());
    }

    FolderLayout mailProfile(String addressColumn) {
        var leading = List.of("path", "mailSubject", addressColumn, "mailCc", "mailSent");
        var byId = columns.stream().collect(java.util.stream.Collectors.toMap(Column::id, column -> column));
        var ordered = Stream.concat(leading.stream().filter(byId::containsKey).map(id -> byId.get(id).visible(true)),
                columns.stream().filter(column -> !leading.contains(column.id()))
                        .map(column -> column.id().equals("snippet") ? column.visible(false) : column)).toList();
        return new FolderLayout(ordered, sort, pageSize, grouping);
    }

    FolderLayout withMissingColumns(FolderLayout defaults) {
        var known = columns.stream().map(Column::id).collect(java.util.stream.Collectors.toSet());
        var added = defaults.columns.stream().filter(column -> !known.contains(column.id())).toList();
        return added.isEmpty() ? this
                : new FolderLayout(Stream.concat(columns.stream(), added.stream()).toList(), sort, pageSize, grouping);
    }

    boolean matchesQueryLayout(GridQuery query) {
        return query == null || sort.equals(query.sort()) && Objects.equals(pageSize, pageSize(query.page()));
    }

    private static Integer pageSize(PageRequest page) {
        return page instanceof PageRequest.Paged paged ? paged.pageSize() : null;
    }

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

    void applyVisibility(DataGrid<?, ?> grid) {
        for (var column : grid.getColumns()) {
            grid.setColumnVisible(column.getId(), columns.stream()
                    .filter(saved -> saved.id().equals(column.getId())).findFirst().map(Column::visible)
                    .orElse(!METADATA_COLUMNS.contains(column.getId())));
        }
    }
}
