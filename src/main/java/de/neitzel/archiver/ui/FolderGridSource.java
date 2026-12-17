package de.neitzel.archiver.ui;

import de.neitzel.archiver.ui.FolderContents.Row;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.DataGridColumn;
import de.neitzel.grid.FilterCondition;
import de.neitzel.grid.FilterValue;
import de.neitzel.grid.GridQuery;
import de.neitzel.grid.GridSource;
import de.neitzel.grid.MemoryColumn;
import de.neitzel.grid.MemoryGridSource;
import de.neitzel.grid.QueryOptions;
import de.neitzel.grid.SortKey;
import de.neitzel.grid.SourceCapabilities;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Keeps filename filtering literal while applying the selected sort order before paging. */
final class FolderGridSource implements GridSource<String, Row> {
    /** Internal sort column, never exposed in the column picker or saved grid setups. */
    private static final String COUNTER = "archiverCounterPath";
    /** IDs of columns displaying the path, including renamed designer columns. */
    private final Set<String> paths = new HashSet<>();
    /** Local grid query engine responsible for filtering, sorting and paging. */
    private final MemoryGridSource<String, Row> source;
    /** Whether the next query should compare filename counters numerically. */
    private boolean numeric;

    /**
     * Maps the declared columns and a private sort key to the same immutable rows.
     *
     * @param grid folder grid supplying column definitions and page limits
     * @param rows current folder projection captured on the JavaFX thread by each query
     */
    FolderGridSource(DataGrid<String, Row> grid, List<Row> rows) {
        var columns = new ArrayList<MemoryColumn<Row>>();
        for (var column : grid.getColumns()) {
            if (FolderLayout.attribute(column).equals("path")) paths.add(column.getId());
            columns.add(new MemoryColumn<>(column.getId(), column.getKind(), row -> value(column, row)));
        }
        columns.add(new MemoryColumn<>(COUNTER, MemoryColumn.Kind.TEXT, row -> numeric
                ? new FilterValue.Text(row.directory() == null ? FileNameOrder.counterKey(row.path()) : row.path()) : null));
        source = new MemoryGridSource<>(() -> rows, Row::key, Comparator.naturalOrder(), columns,
                Thread::startVirtualThread, grid.getMaximumPageSize());
    }

    /**
     * Captures the same typed values used for visible columns and literal filters.
     *
     * @param column declared grid column
     * @param row current file or folder
     * @return typed scalar, or null for missing metadata
     */
    private static FilterValue value(DataGridColumn column, Row row) {
        var value = column.getValue(row);
        if (value == null) return null;
        return switch (column.getKind()) {
            case TEXT -> new FilterValue.Text(value.toString());
            case INTEGER -> new FilterValue.IntegerValue(new BigDecimal(value.toString()).longValueExact());
            case DECIMAL -> new FilterValue.Decimal(new BigDecimal(value.toString()));
            case BOOLEAN -> new FilterValue.BooleanValue((Boolean) value);
        };
    }

    /**
     * Changes the filename comparison for subsequent queries.
     *
     * @param enabled whether numeric comparison is requested
     * @return whether the grid needs to refresh
     */
    boolean setNumeric(boolean enabled) {
        if (numeric == enabled) return false;
        numeric = enabled;
        return true;
    }

    /** {@inheritDoc} */
    @Override public SourceCapabilities capabilities() { return source.capabilities(); }

    /** {@inheritDoc} */
    @Override public String filterExecutionId() { return source.filterExecutionId(); }

    /** {@inheritDoc} */
    @Override public void validateFilter(FilterCondition condition) { source.validateFilter(condition); }

    /** {@inheritDoc} */
    @Override public QueryExecution<String, Row> query(GridQuery query) {
        return query(query, QueryOptions.defaults());
    }

    /** {@inheritDoc} */
    @Override public QueryExecution<String, Row> query(GridQuery query, QueryOptions options) {
        if (!numeric) return source.query(query, options);
        var order = query.sort().isEmpty() ? List.of(new SortKey(COUNTER, SortKey.Direction.ASCENDING))
                : query.sort().stream().map(key -> paths.contains(key.columnId())
                        ? new SortKey(COUNTER, key.direction()) : key).toList();
        return source.query(new GridQuery(query.filters(), order, query.page()), options);
    }
}
