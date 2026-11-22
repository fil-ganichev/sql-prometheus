package org.lokrusta.sqlprometheus.rel;

import org.apache.calcite.plan.Convention;
import org.apache.calcite.plan.RelOptCluster;
import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.plan.RelTraitSet;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelWriter;
import org.apache.calcite.rel.core.TableScan;
import org.lokrusta.sqlprometheus.exec.PrometheusCallShape;
import org.lokrusta.sqlprometheus.schema.PrometheusTable;

import com.google.common.collect.ImmutableList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PrometheusTableScan extends TableScan {
    private final PrometheusTable prometheusTable;
    private final Map<String, String> labelFilters;
    private final WindowBound startBound;
    private final WindowBound endBound;
    private final String promFunction;
    private final String promWindow;
    private final List<String> promArgs;
    private final String rateWindow;
    private final String quantilePhi;
    private final List<String> quantileBy;
    private final String agg;
    private final List<String> aggBy;
    private final List<String> innerScalars;
    private final List<String> scalars;
    private final PrometheusCallShape shape;
    private final boolean collapseLatest;
    private final String stepOverride;
    private final boolean dynamicSpan;

    public PrometheusTableScan(RelOptCluster cluster,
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
        super(cluster, traitSet, ImmutableList.of(), table);
        this.prometheusTable = prometheusTable;
        this.labelFilters = Map.copyOf(labelFilters);
        this.startBound = startBound;
        this.endBound = endBound;
        this.promFunction = promFunction;
        this.promWindow = promWindow;
        this.promArgs = promArgs == null ? List.of() : List.copyOf(promArgs);
        this.rateWindow = rateWindow;
        this.quantilePhi = quantilePhi;
        this.quantileBy = quantileBy == null ? List.of() : List.copyOf(quantileBy);
        this.agg = agg;
        this.aggBy = aggBy == null ? List.of() : List.copyOf(aggBy);
        this.innerScalars = innerScalars == null ? List.of() : List.copyOf(innerScalars);
        this.scalars = scalars == null ? List.of() : List.copyOf(scalars);
        this.shape = shape == null ? PrometheusCallShape.EMPTY : shape;
        this.collapseLatest = collapseLatest;
        this.stepOverride = stepOverride;
        this.dynamicSpan = dynamicSpan;
    }

    public static PrometheusTableScan create(RelOptCluster cluster,
                                             RelOptTable table,
                                             PrometheusTable prometheusTable) {
        return new PrometheusTableScan(
                cluster,
                cluster.traitSetOf(Convention.NONE),
                table,
                prometheusTable,
                Map.of(),
                null,
                null,
                null,
                null,
                List.of(),
                null,
                null,
                List.of(),
                null,
                List.of(),
                List.of(),
                List.of(),
                PrometheusCallShape.EMPTY,
                false,
                null,
                false);
    }

    public PrometheusTable getPrometheusTable() {
        return prometheusTable;
    }

    public Map<String, String> getLabelFilters() {
        return labelFilters;
    }

    public WindowBound getStartBound() {
        return startBound;
    }

    public WindowBound getEndBound() {
        return endBound;
    }

    public boolean hasTimeBound() {
        return startBound != null || endBound != null;
    }

    public boolean dynamicSpan() {
        return dynamicSpan;
    }

    public Long getStartMillis() {
        return startBound == null ? null : startBound.absolute();
    }

    public Long getEndMillis() {
        return endBound == null ? null : endBound.absolute();
    }

    private static Object explain(WindowBound bound) {
        if (bound == null) {
            return null;
        }
        String clock = bound.explain();
        return clock != null ? clock : bound.absolute();
    }

    public String getPromFunction() {
        return promFunction;
    }

    public String getPromWindow() {
        return promWindow;
    }

    public List<String> getPromArgs() {
        return promArgs;
    }

    public String promArgSpec() {
        return promArgs.isEmpty() ? null : String.join(", ", promArgs);
    }

    public String getRateWindow() {
        return rateWindow;
    }

    public String getQuantilePhi() {
        return quantilePhi;
    }

    public List<String> getQuantileBy() {
        return quantileBy;
    }

    public String getAgg() {
        return agg;
    }

    public List<String> getAggBy() {
        return aggBy;
    }

    public String aggBySpec() {
        return aggBy.isEmpty() ? null : String.join(", ", aggBy);
    }

    public List<String> getInnerScalars() {
        return innerScalars;
    }

    public String innerScalarSpec() {
        return innerScalars.isEmpty() ? null : String.join(",", innerScalars);
    }

    public List<String> getScalars() {
        return scalars;
    }

    public String quantileBySpec() {
        return quantileBy.isEmpty() ? null : String.join(", ", quantileBy);
    }

    public String scalarSpec() {
        return scalars.isEmpty() ? null : String.join(",", scalars);
    }

    public PrometheusCallShape getShape() {
        return shape;
    }

    public String shapeSpec() {
        return shape.spec();
    }

    public boolean isCollapseLatest() {
        return collapseLatest;
    }

    public String step() {
        return stepOverride != null ? stepOverride : prometheusTable.options().step();
    }

    public String getStepOverride() {
        return stepOverride;
    }

    public PrometheusTableScan withFilters(Map<String, String> labelFilters, WindowBound startBound, WindowBound endBound) {
        Map<String, String> merged = new LinkedHashMap<>(this.labelFilters);
        merged.putAll(labelFilters);
        return rebuild(getTraitSet(), merged, startBound, endBound, promFunction, promWindow, promArgs, rateWindow, quantilePhi, quantileBy, agg, aggBy, innerScalars, scalars, shape, collapseLatest, stepOverride, dynamicSpan);
    }

    public PrometheusTableScan withFunction(String promFunction, String promWindow) {
        return withCall(promFunction, promWindow, List.of());
    }

    public PrometheusTableScan withCall(String promFunction, String promWindow, List<String> scalars) {
        return withCall(promFunction, promWindow, List.of(), null, List.of(), List.of(), scalars, null);
    }

    public PrometheusTableScan withCall(String promFunction,
                                        String promWindow,
                                        List<String> promArgs,
                                        String agg,
                                        List<String> aggBy,
                                        List<String> innerScalars,
                                        List<String> scalars,
                                        PrometheusCallShape shape) {
        List<String> merged = new ArrayList<>(this.scalars);
        if (scalars != null) {
            merged.addAll(scalars);
        }
        List<String> mergedInner = new ArrayList<>(this.innerScalars);
        if (innerScalars != null) {
            mergedInner.addAll(innerScalars);
        }
        String function = promFunction != null ? promFunction : this.promFunction;
        String window = promFunction != null ? promWindow : this.promWindow;
        List<String> args = promFunction != null ? (promArgs == null ? List.of() : promArgs) : this.promArgs;
        String aggregation = agg != null ? agg : this.agg;
        List<String> by = agg != null ? (aggBy == null ? List.of() : aggBy) : this.aggBy;
        PrometheusCallShape nextShape = shape == null || shape.isEmpty() ? this.shape : shape;
        return rebuild(getTraitSet(), labelFilters, startBound, endBound, function, window, args, rateWindow, quantilePhi, quantileBy, aggregation, by, mergedInner, merged, nextShape, collapseLatest, stepOverride, dynamicSpan);
    }

    public PrometheusTableScan withRateWindow(String rateWindow) {
        return rebuild(getTraitSet(), labelFilters, startBound, endBound, promFunction, promWindow, promArgs, rateWindow, quantilePhi, quantileBy, agg, aggBy, innerScalars, scalars, shape, collapseLatest, stepOverride, dynamicSpan);
    }

    public PrometheusTableScan withQuantile(String quantilePhi, List<String> quantileBy, String rateWindow) {
        return withQuantile(quantilePhi, quantileBy, rateWindow, false, null, false);
    }

    public PrometheusTableScan withQuantile(String quantilePhi,
                                            List<String> quantileBy,
                                            String rateWindow,
                                            boolean collapseLatest,
                                            String stepOverride,
                                            boolean dynamicSpan) {
        String window = dynamicSpan ? null : (rateWindow != null ? rateWindow : this.rateWindow);
        String step = dynamicSpan ? null : stepOverride;
        return rebuild(getTraitSet(), labelFilters, startBound, endBound, promFunction, promWindow, promArgs, window, quantilePhi, quantileBy, agg, aggBy, innerScalars, scalars, shape, collapseLatest, step, dynamicSpan);
    }

    public String filterSpec() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : labelFilters.entrySet()) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            String stored = entry.getValue();
            if (stored.startsWith("!=")) {
                builder.append(entry.getKey()).append("!=").append(stored.substring(2));
            } else {
                builder.append(entry.getKey()).append('=').append(stored);
            }
        }
        return builder.toString();
    }

    @Override
    public RelNode copy(RelTraitSet traitSet, List<RelNode> inputs) {
        return rebuild(traitSet, labelFilters, startBound, endBound, promFunction, promWindow, promArgs, rateWindow, quantilePhi, quantileBy, agg, aggBy, innerScalars, scalars, shape, collapseLatest, stepOverride, dynamicSpan);
    }

    private PrometheusTableScan rebuild(RelTraitSet traitSet,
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
        return new PrometheusTableScan(
                getCluster(),
                traitSet,
                getTable(),
                prometheusTable,
                labelFilters,
                startBound,
                endBound,
                promFunction,
                promWindow,
                promArgs,
                rateWindow,
                quantilePhi,
                quantileBy,
                agg,
                aggBy,
                innerScalars,
                scalars,
                shape,
                collapseLatest,
                stepOverride,
                dynamicSpan);
    }

    @Override
    public RelWriter explainTerms(RelWriter pw) {
        return super.explainTerms(pw)
                .itemIf("filters", labelFilters, !labelFilters.isEmpty())
                .itemIf("defaultRange", "last 15m", startBound == null && endBound == null)
                .itemIf("start", explain(startBound), startBound != null)
                .itemIf("end", explain(endBound), endBound != null)
                .itemIf("function", promFunction, promFunction != null)
                .itemIf("window", promWindow, promWindow != null)
                .itemIf("args", promArgSpec(), !promArgs.isEmpty())
                .itemIf("range", rateWindow, rateWindow != null)
                .itemIf("quantile", quantilePhi, quantilePhi != null)
                .itemIf("collapse", collapseLatest, collapseLatest)
                .itemIf("step", stepOverride, stepOverride != null)
                .itemIf("sumBy", quantileBySpec(), quantilePhi != null)
                .itemIf("inner", innerScalarSpec(), !innerScalars.isEmpty())
                .itemIf("agg", agg, agg != null)
                .itemIf("aggBy", aggBySpec(), !aggBy.isEmpty())
                .itemIf("scalars", scalarSpec(), !scalars.isEmpty())
                .itemIf("offset", shape.offset(), shape.offset() != null)
                .itemIf("rank", shape.rank() + "(" + shape.rankCount() + ")", shape.rank() != null)
                .itemIf("over", shape.outerFunction() + "[" + shape.outerWindow() + "]", shape.outerFunction() != null)
                .itemIf("label", shape.labelDst(), shape.labelDst() != null);
    }
}
