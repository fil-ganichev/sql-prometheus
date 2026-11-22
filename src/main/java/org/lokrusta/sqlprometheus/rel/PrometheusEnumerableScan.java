package org.lokrusta.sqlprometheus.rel;

import org.apache.calcite.adapter.enumerable.EnumerableConvention;
import org.apache.calcite.adapter.enumerable.EnumerableRel;
import org.apache.calcite.adapter.enumerable.EnumerableRelImplementor;
import org.apache.calcite.adapter.enumerable.JavaRowFormat;
import org.apache.calcite.adapter.enumerable.PhysType;
import org.apache.calcite.adapter.enumerable.PhysTypeImpl;
import org.apache.calcite.linq4j.tree.Blocks;
import org.apache.calcite.linq4j.tree.Expressions;
import org.apache.calcite.linq4j.tree.Types;
import org.apache.calcite.plan.RelOptCluster;
import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.plan.RelTraitSet;
import org.apache.calcite.rel.RelNode;
import org.lokrusta.sqlprometheus.exec.PrometheusCallShape;
import org.lokrusta.sqlprometheus.schema.PrometheusTable;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

public class PrometheusEnumerableScan extends PrometheusTableScan implements EnumerableRel {
    public PrometheusEnumerableScan(RelOptCluster cluster,
                                    RelTraitSet traitSet,
                                    RelOptTable table,
                                    PrometheusTable prometheusTable,
                                    Map<String, String> labelFilters,
                                    WindowBound startBound,
                                    WindowBound endBound,
                                    String promFunction,
                                    String promWindow,
                                    List<String> promArgs,
                                    String rateWindow,
                                    String quantilePhi,
                                    List<String> quantileBy,
                                    String agg,
                                    List<String> aggBy,
                                    List<String> innerScalars,
                                    List<String> scalars,
                                    PrometheusCallShape shape,
                                    boolean collapseLatest,
                                    String stepOverride,
                                    boolean dynamicSpan) {
        super(cluster, traitSet, table, prometheusTable, labelFilters, startBound, endBound,
                promFunction, promWindow, promArgs, rateWindow, quantilePhi, quantileBy, agg, aggBy, innerScalars, scalars, shape,
                collapseLatest, stepOverride, dynamicSpan);
    }

    public static PrometheusEnumerableScan create(PrometheusTableScan logical) {
        return new PrometheusEnumerableScan(
                logical.getCluster(),
                logical.getTraitSet().replace(EnumerableConvention.INSTANCE),
                logical.getTable(),
                logical.getPrometheusTable(),
                logical.getLabelFilters(),
                logical.getStartBound(),
                logical.getEndBound(),
                logical.getPromFunction(),
                logical.getPromWindow(),
                logical.getPromArgs(),
                logical.getRateWindow(),
                logical.getQuantilePhi(),
                logical.getQuantileBy(),
                logical.getAgg(),
                logical.getAggBy(),
                logical.getInnerScalars(),
                logical.getScalars(),
                logical.getShape(),
                logical.isCollapseLatest(),
                logical.getStepOverride(),
                logical.dynamicSpan());
    }

    @Override
    public RelNode copy(RelTraitSet traitSet, List<RelNode> inputs) {
        return new PrometheusEnumerableScan(
                getCluster(),
                traitSet,
                getTable(),
                getPrometheusTable(),
                getLabelFilters(),
                getStartBound(),
                getEndBound(),
                getPromFunction(),
                getPromWindow(),
                getPromArgs(),
                getRateWindow(),
                getQuantilePhi(),
                getQuantileBy(),
                getAgg(),
                getAggBy(),
                getInnerScalars(),
                getScalars(),
                getShape(),
                isCollapseLatest(),
                getStepOverride(),
                dynamicSpan());
    }

    @Override
    public Result implement(EnumerableRelImplementor implementor, Prefer pref) {
        PhysType physType = PhysTypeImpl.of(
                implementor.getTypeFactory(),
                getRowType(),
                JavaRowFormat.ARRAY);
        Method query = Types.lookupMethod(
                PrometheusTable.class,
                "query",
                String.class,
                String.class,
                String.class,
                String.class,
                Long.class,
                Long.class,
                String.class,
                Long.class,
                String.class,
                Long.class,
                boolean.class,
                int.class,
                String.class,
                int.class,
                int.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                boolean.class);
        return implementor.result(physType, Blocks.toBlock(Expressions.call(
                query,
                Expressions.constant(getPrometheusTable().baseUrl()),
                Expressions.constant(getPrometheusTable().metric()),
                Expressions.constant(String.join(",", getPrometheusTable().labelColumns())),
                Expressions.constant(filterSpec()),
                constantLong(getStartMillis()),
                constantLong(getEndMillis()),
                Expressions.constant(clock(getStartBound()), String.class),
                constantLong(offset(getStartBound())),
                Expressions.constant(clock(getEndBound()), String.class),
                constantLong(offset(getEndBound())),
                Expressions.constant(dynamicSpan(), boolean.class),
                Expressions.constant(getPrometheusTable().options().maxRows(), int.class),
                Expressions.constant(step()),
                Expressions.constant(getPrometheusTable().options().connectTimeoutSeconds(), int.class),
                Expressions.constant(getPrometheusTable().options().queryTimeoutSeconds(), int.class),
                Expressions.constant(getPromFunction(), String.class),
                Expressions.constant(getPromWindow(), String.class),
                Expressions.constant(promArgSpec(), String.class),
                Expressions.constant(getRateWindow(), String.class),
                Expressions.constant(getQuantilePhi(), String.class),
                Expressions.constant(quantileBySpec(), String.class),
                Expressions.constant(scalarSpec(), String.class),
                Expressions.constant(innerScalarSpec(), String.class),
                Expressions.constant(getAgg(), String.class),
                Expressions.constant(aggBySpec(), String.class),
                Expressions.constant(shapeSpec(), String.class),
                Expressions.constant(isCollapseLatest(), boolean.class))));
    }

    private static org.apache.calcite.linq4j.tree.Expression constantLong(Long value) {
        return value == null
                ? Expressions.constant(null, Long.class)
                : Expressions.constant(value, Long.class);
    }

    private static String clock(WindowBound bound) {
        return bound == null ? null : bound.clock();
    }

    private static Long offset(WindowBound bound) {
        return bound == null || bound.clock() == null ? null : bound.offset();
    }
}
