package org.lokrusta.sqlprometheus.schema;

import org.apache.calcite.DataContext;
import org.apache.calcite.linq4j.AbstractEnumerable;
import org.apache.calcite.linq4j.Enumerable;
import org.apache.calcite.linq4j.Enumerator;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.schema.ScannableTable;
import org.apache.calcite.schema.Schema.TableType;
import org.apache.calcite.schema.Statistic;
import org.apache.calcite.schema.Statistics;
import org.apache.calcite.schema.TranslatableTable;
import org.apache.calcite.schema.impl.AbstractTable;
import org.apache.calcite.sql.type.SqlTypeName;
import org.lokrusta.sqlprometheus.exec.PrometheusOptions;
import org.lokrusta.sqlprometheus.exec.PrometheusRowIterator;
import org.lokrusta.sqlprometheus.rel.PrometheusTableScan;
import org.lokrusta.sqlprometheus.rel.WindowBound;
import org.lokrusta.sqlprometheus.sql.PrometheusSqlOperatorTable;

import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.rel.RelNode;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PrometheusTable extends AbstractTable implements ScannableTable, TranslatableTable {
    public static final long DEFAULT_RANGE_MILLIS = 15L * 60L * 1000L;

    private final String baseUrl;
    private final String metric;
    private final List<String> labelColumns;
    private final PrometheusOptions options;

    private PrometheusTable(String baseUrl, String metric, List<String> labelColumns, PrometheusOptions options) {
        this.baseUrl = baseUrl;
        this.metric = metric;
        this.labelColumns = List.copyOf(labelColumns);
        this.options = options;
    }

    public static PrometheusTable metric(String baseUrl, String name, List<String> labelColumns, PrometheusOptions options) {
        return new PrometheusTable(baseUrl, name, labelColumns, options);
    }

    public static PrometheusTable cpu(String baseUrl, PrometheusOptions options) {
        return new PrometheusTable(baseUrl, "node_cpu_seconds_total", List.of("instance", "mode"), options);
    }

    public static PrometheusTable podInfo(String baseUrl, PrometheusOptions options) {
        return new PrometheusTable(baseUrl, "kube_pod_info", List.of("node", "pod"), options);
    }

    public static PrometheusTable containerCpu(String baseUrl, PrometheusOptions options) {
        return new PrometheusTable(baseUrl, "container_cpu_usage_seconds_total", List.of("instance", "image"), options);
    }

    public static PrometheusTable requestDuration(String baseUrl, PrometheusOptions options) {
        return new PrometheusTable(
                baseUrl,
                "http_request_duration_seconds_bucket",
                List.of("service_name", "le", "instance"),
                options);
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String metric() {
        return metric;
    }

    public List<String> labelColumns() {
        return labelColumns;
    }

    public PrometheusOptions options() {
        return options;
    }

    @Override
    public RelDataType getRowType(RelDataTypeFactory typeFactory) {
        RelDataTypeFactory.Builder builder = typeFactory.builder();
        builder.add("timestamp", SqlTypeName.TIMESTAMP);
        builder.add("value", SqlTypeName.DOUBLE);
        for (String label : labelColumns) {
            SqlTypeName type = "le".equals(label) ? SqlTypeName.DOUBLE : SqlTypeName.VARCHAR;
            builder.add(label, typeFactory.createSqlType(type));
        }
        return builder.build();
    }

    @Override
    public Statistic getStatistic() {
        return Statistics.UNKNOWN;
    }

    @Override
    public TableType getJdbcTableType() {
        return TableType.TABLE;
    }

    @Override
    public Enumerable<Object[]> scan(DataContext root) {
        return query(baseUrl, metric, String.join(",", labelColumns), "", null, null,
                null, null, null, null, false,
                options.maxRows(), options.step(), options.connectTimeoutSeconds(), options.queryTimeoutSeconds(),
                null, null, null, null, null, null, null, null, null, null, null, false);
    }

    @Override
    public RelNode toRel(RelOptTable.ToRelContext context, RelOptTable relOptTable) {
        return PrometheusTableScan.create(context.getCluster(), relOptTable, this);
    }

    public static long[] resolveWindow(Long startMillis,
                                       String startClock,
                                       Long startOffset,
                                       Long endMillis,
                                       String endClock,
                                       Long endOffset,
                                       long now) {
        long end = resolveEdge(endMillis, endClock, endOffset, now, true, 0);
        long start = resolveEdge(startMillis, startClock, startOffset, now, false, end);
        return new long[] {start, end};
    }

    public static Long constantSpanMillis(WindowBound start, WindowBound end) {
        if (start == null) {
            return DEFAULT_RANGE_MILLIS;
        }
        if (end == null) {
            if (start.isClock() && WindowBound.NOW.equals(start.clock())) {
                return Math.max(1L, -start.offset());
            }
            return null;
        }
        if (start.isClock() && start.clock().equals(end.clock())) {
            return Math.max(1L, end.offset() - start.offset());
        }
        if (!start.isClock() && !end.isClock() && start.absolute() != null && end.absolute() != null) {
            return Math.max(1L, end.absolute() - start.absolute());
        }
        return null;
    }

    public static Enumerable<Object[]> query(String baseUrl,
                                             String metric,
                                             String labelColumns,
                                             String filters,
                                             Long startMillis,
                                             Long endMillis,
                                             String startClock,
                                             Long startOffset,
                                             String endClock,
                                             Long endOffset,
                                             boolean dynamicSpan,
                                             int maxRows,
                                             String step,
                                             int connectTimeoutSeconds,
                                             int queryTimeoutSeconds,
                                             String promFunction,
                                             String promWindow,
                                             String promArgs,
                                             String rateWindow,
                                             String quantilePhi,
                                             String quantileBy,
                                             String scalars,
                                             String innerScalars,
                                             String agg,
                                             String aggBy,
                                             String callShape,
                                             boolean collapseLatest) {
        long now = System.currentTimeMillis();
        long end = resolveEdge(endMillis, endClock, endOffset, now, true, 0);
        long start = resolveEdge(startMillis, startClock, startOffset, now, false, end);
        String span = dynamicSpan ? PrometheusSqlOperatorTable.promqlSpan(Math.max(1L, end - start)) : null;
        String range = span != null ? span : rateWindow;
        String resolvedStep = span != null ? span : step;
        List<String> columns = labelColumns == null || labelColumns.isEmpty()
                ? List.of()
                : Arrays.asList(labelColumns.split(","));
        Map<String, String> labelFilters = decodeFilters(filters);
        return new AbstractEnumerable<>() {
            @Override
            public Enumerator<Object[]> enumerator() {
                PrometheusRowIterator rows = PrometheusRowIterator.query(
                        baseUrl, metric, columns, labelFilters, start, end, maxRows,
                        resolvedStep, connectTimeoutSeconds, queryTimeoutSeconds,
                        promFunction, promWindow, promArgs, range, quantilePhi, quantileBy, scalars, innerScalars, agg, aggBy,
                        callShape, collapseLatest);
                return new Enumerator<>() {
                    private Object[] current;

                    @Override
                    public Object[] current() {
                        return current;
                    }

                    @Override
                    public boolean moveNext() {
                        if (!rows.hasNext()) {
                            return false;
                        }
                        current = rows.next();
                        return true;
                    }

                    @Override
                    public void reset() {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void close() {
                    }
                };
            }
        };
    }

    private static long resolveEdge(Long absolute,
                                    String clock,
                                    Long offset,
                                    long now,
                                    boolean endSide,
                                    long resolvedEnd) {
        if (clock != null) {
            long base = WindowBound.TODAY.equals(clock) ? startOfLocalDay(now) : now;
            return base + (offset == null ? 0L : offset);
        }
        if (absolute != null) {
            return absolute;
        }
        return endSide ? now : resolvedEnd - DEFAULT_RANGE_MILLIS;
    }

    private static long startOfLocalDay(long now) {
        ZoneId zone = ZoneId.systemDefault();
        return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli();
    }

    private static Map<String, String> decodeFilters(String filters) {
        Map<String, String> decoded = new LinkedHashMap<>();
        if (filters == null || filters.isEmpty()) {
            return decoded;
        }
        for (String entry : filters.split("\n")) {
            int equals = entry.indexOf('=');
            int notEquals = entry.indexOf("!=");
            if (notEquals >= 0 && equals == notEquals + 1) {
                decoded.put(entry.substring(0, notEquals), "!=" + entry.substring(equals + 1));
            } else if (equals > 0) {
                decoded.put(entry.substring(0, equals), entry.substring(equals + 1));
            }
        }
        return decoded;
    }
}
