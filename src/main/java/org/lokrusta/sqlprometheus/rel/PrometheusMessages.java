package org.lokrusta.sqlprometheus.rel;

import org.apache.calcite.plan.RelOptUtil;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rex.RexCall;
import org.apache.calcite.rex.RexInputRef;
import org.apache.calcite.rex.RexLiteral;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.type.SqlTypeName;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed English texts for queries the planner rejects.
 * Each text says what is wrong and, when a rewrite exists, which construct to use.
 * The text does not include a sample query.
 */
public final class PrometheusMessages {
    public static final String LABEL_OR = """
            A Prometheus selector accepts label = 'literal' and label <> 'literal' combined with AND.
            OR of such comparisons is not one selector. Write one SELECT per alternative and combine them with UNION.
            An aggregate around the function, such as MAX, stays in your query.
            """;

    public static final String LABEL_OTHER = """
            A Prometheus selector accepts label = 'literal' and label <> 'literal' combined with AND.
            LIKE and a comparison of two labels do not fit one selector.
            Run the function on every series and filter an alias of the result.
            To apply the filter before the function, replace a pattern with concrete equalities and combine those queries with UNION.
            """;

    public static final String TWO_EXPRESSIONS = """
            One scan computes one PromQL expression, so each PROM_* call is its own query.
            To return several results from one statement, JOIN one scan per call on "timestamp". That is still one request per call.
            """;

    public static final String COMPLEX_VALUE = """
            One comparison of "value" with a number belongs in PROM_*_WHEN.
            OR, two comparisons, or a function of "value" cannot be applied before the function.
            Keep a single comparison in PROM_*_WHEN, or run the function on every series and filter an alias.
            """;

    public static final String FOLD_AGGREGATE = """
            SUM, AVG, MIN, MAX and COUNT over PROM_SUM, PROM_MIN, PROM_MAX, PROM_AVG or PROM_COUNT fold series that Prometheus has already folded.
            To fold time, put a range function such as PROM_RATE under the SQL aggregate.
            To fold series, keep the PROM_ aggregate and drop the SQL aggregate.
            """;

    public static final String JOIN_TIMESTAMP = """
            A JOIN of two query_range scans needs an equality on "timestamp".
            Without it, rows from different times multiply.
            Add that equality to the join condition.
            """;

    public static final String PERCENTILE_COLUMN = """
            histogram_quantile does not return le as a column, and it does not return a label that is absent from GROUP BY.
            Drop that comparison. ORDER BY le only marks the histogram bucket.
            """;

    public static final String TWO_PERCENTILES = """
            One scan computes one PERCENTILE_CONT.
            Put a second percentile in a separate query, or JOIN two such queries on "timestamp".
            """;

    public static final String FLOOR_GROUP = """
            PERCENTILE_CONT accepts one FLOOR("timestamp" TO unit) in GROUP BY.
            The unit must be SECOND, MINUTE, HOUR, DAY or WEEK. MONTH, QUARTER and YEAR are not a fixed PromQL duration.
            """;

    public static final String JOINED_LABEL = """
            A label predicate on the joined metric is applied after the function, because the function runs on the other metric.
            Move the comparison onto the metric that the function reads.
            """;

    public static final String VALUE_BESIDE_WHEN = """
            PROM_*_WHEN already compares "value" before the function.
            A WHERE predicate on "value" would filter the function result a second time.
            Remove that predicate, or filter an alias of the result.
            """;

    public static final String RAW_AND_FUNCTION = """
            The select list reads both the raw "value" column and a Prometheus function on the same scan.
            After the function is pushed, both columns would show the function result.
            Drop "value" from the select list, or read the raw samples in a separate query.
            """;

    public static final String NESTED_AGGREGATE = """
            A Prometheus aggregate cannot wrap another Prometheus aggregate.
            Use one aggregate. A range function may sit under it.
            """;

    private PrometheusMessages() {
    }

    public static String labelCondition(RexNode condition, RelNode scope) {
        List<String> fields = scope.getRowType().getFieldNames();
        List<RexNode> rest = new ArrayList<>();
        for (RexNode conjunct : RelOptUtil.conjunctions(condition)) {
            if (!isTimestamp(conjunct, fields) && !isLabelCompare(conjunct, fields)) {
                rest.add(conjunct);
            }
        }
        if (!rest.isEmpty()) {
            RexNode remainder = rest.size() == 1 ? rest.get(0) : compose(scope, SqlKind.AND, rest);
            List<List<RexNode>> terms = dnf(remainder);
            if (!terms.isEmpty() && terms.stream().allMatch(term -> term.stream().allMatch(node -> isLabelCompare(node, fields)))) {
                return LABEL_OR;
            }
        }
        return LABEL_OTHER;
    }

    private static List<List<RexNode>> dnf(RexNode node) {
        List<RexNode> or = RelOptUtil.disjunctions(node);
        if (or.size() > 1) {
            List<List<RexNode>> terms = new ArrayList<>();
            for (RexNode part : or) {
                terms.addAll(dnf(part));
            }
            return terms;
        }
        List<RexNode> and = RelOptUtil.conjunctions(node);
        if (and.size() > 1) {
            List<List<RexNode>> product = new ArrayList<>();
            product.add(new ArrayList<>());
            for (RexNode part : and) {
                List<List<RexNode>> next = new ArrayList<>();
                for (List<RexNode> left : product) {
                    for (List<RexNode> right : dnf(part)) {
                        List<RexNode> merged = new ArrayList<>(left);
                        merged.addAll(right);
                        next.add(merged);
                    }
                }
                product = next;
            }
            return product;
        }
        return List.of(List.of(node));
    }

    private static boolean isLabelCompare(RexNode node, List<String> fields) {
        RexCall call = comparison(node);
        if (call == null || (call.getKind() != SqlKind.EQUALS && call.getKind() != SqlKind.NOT_EQUALS)) {
            return false;
        }
        RexInputRef ref = inputRef(call.getOperands().get(0));
        RexLiteral literal = charLiteral(call.getOperands().get(1));
        if (ref == null || literal == null) {
            ref = inputRef(call.getOperands().get(1));
            literal = charLiteral(call.getOperands().get(0));
        }
        return ref != null && literal != null && isLabel(ref.getIndex(), fields);
    }

    private static boolean isTimestamp(RexNode node, List<String> fields) {
        RexCall call = comparison(node);
        if (call == null) {
            return false;
        }
        RexInputRef left = inputRef(call.getOperands().get(0));
        RexInputRef right = inputRef(call.getOperands().get(1));
        if (left != null && right != null) {
            return false;
        }
        RexInputRef ref = left != null ? left : right;
        return ref != null && isTimestamp(ref.getIndex(), fields);
    }

    private static boolean isLabel(int index, List<String> fields) {
        if (index < 0 || index >= fields.size()) {
            return false;
        }
        String name = fields.get(index);
        return !"timestamp".equalsIgnoreCase(name) && !"value".equalsIgnoreCase(name);
    }

    private static boolean isTimestamp(int index, List<String> fields) {
        return index >= 0 && index < fields.size() && "timestamp".equalsIgnoreCase(fields.get(index));
    }

    private static RexNode compose(RelNode scope, SqlKind kind, List<RexNode> nodes) {
        return kind == SqlKind.AND
                ? org.apache.calcite.rex.RexUtil.composeConjunction(scope.getCluster().getRexBuilder(), nodes)
                : org.apache.calcite.rex.RexUtil.composeDisjunction(scope.getCluster().getRexBuilder(), nodes);
    }

    private static RexCall comparison(RexNode node) {
        if (node instanceof RexCall call && node.isA(SqlKind.BINARY_COMPARISON) && call.getOperands().size() == 2) {
            return call;
        }
        return null;
    }

    private static RexInputRef inputRef(RexNode node) {
        if (node instanceof RexInputRef ref) {
            return ref;
        }
        if (node instanceof RexCall call && call.getKind() == SqlKind.CAST && !call.getOperands().isEmpty()) {
            return inputRef(call.getOperands().get(0));
        }
        return null;
    }

    private static RexLiteral literal(RexNode node) {
        if (node instanceof RexLiteral literal) {
            return literal;
        }
        if (node instanceof RexCall call && call.getKind() == SqlKind.CAST && !call.getOperands().isEmpty()) {
            return literal(call.getOperands().get(0));
        }
        return null;
    }

    private static RexLiteral charLiteral(RexNode node) {
        RexLiteral literal = literal(node);
        if (literal == null) {
            return null;
        }
        SqlTypeName type = literal.getTypeName();
        return type == SqlTypeName.CHAR || type == SqlTypeName.VARCHAR ? literal : null;
    }
}
