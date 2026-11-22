package org.lokrusta.sqlprometheus.rel;

import org.apache.calcite.plan.RelOptRuleCall;
import org.apache.calcite.plan.RelOptUtil;
import org.apache.calcite.plan.RelRule;
import org.apache.calcite.rel.logical.LogicalFilter;
import org.apache.calcite.rex.RexBuilder;
import org.apache.calcite.rex.RexCall;
import org.apache.calcite.rex.RexInputRef;
import org.apache.calcite.rex.RexLiteral;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.rex.RexUtil;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.type.SqlTypeFamily;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.util.TimestampString;
import org.apache.calcite.util.TimestampWithTimeZoneString;
import org.lokrusta.sqlprometheus.sql.PrometheusSqlOperatorTable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PrometheusFilterRule extends RelRule<RelRule.Config> {
    private static final class Config extends FixedOperandConfig {
        private static final Config INSTANCE = new Config();

        private Config() {
            super("PrometheusFilterRule",
                    b0 -> b0.operand(LogicalFilter.class).oneInput(b1 ->
                            b1.operand(PrometheusTableScan.class).noInputs()));
        }

        @Override
        public PrometheusFilterRule toRule() {
            return new PrometheusFilterRule(this);
        }
    }

    public static final PrometheusFilterRule INSTANCE = Config.INSTANCE.toRule();

    private PrometheusFilterRule(RelRule.Config config) {
        super(config);
    }

    @Override
    public void onMatch(RelOptRuleCall call) {
        LogicalFilter filter = call.rel(0);
        PrometheusTableScan scan = call.rel(1);
        List<RexNode> conjuncts = RelOptUtil.conjunctions(filter.getCondition());
        Map<String, String> labels = new LinkedHashMap<>();
        WindowBound start = scan.getStartBound();
        WindowBound end = scan.getEndBound();
        String rateWindow = scan.getRateWindow();
        List<RexNode> remaining = new ArrayList<>();
        List<String> names = scan.getRowType().getFieldNames();

        for (RexNode conjunct : conjuncts) {
            TimeBound bound = boundOf(conjunct);
            if (bound != null) {
                start = bound.start != null ? bound.start : start;
                end = bound.end != null ? bound.end : end;
                if (bound.rateWindow != null && (rateWindow == null || bound.start != null)) {
                    rateWindow = bound.rateWindow;
                }
                continue;
            }
            if (!absorbLabel(conjunct, names, labels)) {
                remaining.add(conjunct);
            }
        }
        if (remaining.size() == conjuncts.size()) {
            return;
        }

        PrometheusTableScan pushed = scan.withFilters(labels, start, end);
        if (rateWindow != null && !rateWindow.equals(scan.getRateWindow())) {
            pushed = pushed.withRateWindow(rateWindow);
        }
        if (remaining.isEmpty()) {
            call.transformTo(pushed);
            return;
        }
        RexBuilder rexBuilder = filter.getCluster().getRexBuilder();
        call.transformTo(filter.copy(
                filter.getTraitSet(),
                pushed,
                RexUtil.composeConjunction(rexBuilder, remaining)));
    }

    private static boolean absorbLabel(RexNode conjunct, List<String> names, Map<String, String> labels) {
        if (!(conjunct instanceof RexCall call) || call.getOperands().size() != 2) {
            return false;
        }
        Side left = side(call.getOperands().get(0));
        Side right = side(call.getOperands().get(1));
        Side refSide = left.ref != null ? left : right;
        Side literalSide = left.literal != null ? left : right;
        if (refSide.ref == null || literalSide.literal == null) {
            return false;
        }
        int index = refSide.ref.getIndex();
        if (index >= 2 && isChar(literalSide.literal)
                && (call.getKind() == SqlKind.EQUALS || call.getKind() == SqlKind.NOT_EQUALS)) {
            String value = RexLiteral.stringValue(literalSide.literal);
            if (call.getKind() == SqlKind.NOT_EQUALS) {
                value = "!=" + value;
            }
            labels.put(names.get(index), value);
            return true;
        }
        return false;
    }

    private static TimeBound boundOf(RexNode conjunct) {
        if (!(conjunct instanceof RexCall call) || call.getOperands().size() != 2 || !isTimeKind(call.getKind())) {
            return null;
        }
        RexInputRef ref = inputRef(call.getOperands().get(0));
        RexNode other = call.getOperands().get(1);
        SqlKind kind = call.getKind();
        if (ref == null || ref.getIndex() != 0) {
            ref = inputRef(call.getOperands().get(1));
            other = call.getOperands().get(0);
            kind = kind.reverse();
        }
        if (ref == null || ref.getIndex() != 0) {
            return null;
        }
        WindowBound value = boundValue(other);
        if (value == null) {
            return null;
        }
        String rateWindow = rateWindowOf(other);
        return switch (kind) {
            case EQUALS -> new TimeBound(value, value, rateWindow);
            case GREATER_THAN -> new TimeBound(value.plus(1), null, rateWindow);
            case GREATER_THAN_OR_EQUAL -> new TimeBound(value, null, rateWindow);
            case LESS_THAN -> new TimeBound(null, value.plus(-1), rateWindow);
            case LESS_THAN_OR_EQUAL -> new TimeBound(null, value, rateWindow);
            default -> null;
        };
    }

    private static WindowBound boundValue(RexNode node) {
        if (node instanceof RexLiteral literal) {
            Long millis = literalMillis(literal);
            return millis == null ? null : WindowBound.absolute(millis);
        }
        if (!(node instanceof RexCall call)) {
            return null;
        }
        if (call.getKind() == SqlKind.CAST && !call.getOperands().isEmpty()) {
            return boundValue(call.getOperands().get(0));
        }
        String name = call.getOperator().getName();
        if (isInstant(name)) {
            return WindowBound.clock(WindowBound.NOW, 0);
        }
        if ("CURRENT_DATE".equalsIgnoreCase(name)) {
            return WindowBound.clock(WindowBound.TODAY, 0);
        }
        if ((call.getKind() == SqlKind.MINUS || call.getKind() == SqlKind.PLUS) && call.getOperands().size() == 2) {
            return shifted(call);
        }
        return null;
    }

    private static WindowBound shifted(RexCall call) {
        RexNode leftNode = call.getOperands().get(0);
        RexNode rightNode = call.getOperands().get(1);
        WindowBound left = boundValue(leftNode);
        WindowBound right = boundValue(rightNode);
        boolean minus = call.getKind() == SqlKind.MINUS;
        if (left != null && left.isClock()) {
            Long delta = shiftMillis(right, rightNode);
            if (delta == null) {
                return null;
            }
            return left.plus(minus ? -delta : delta);
        }
        if (!minus && right != null && right.isClock()) {
            Long delta = shiftMillis(left, leftNode);
            if (delta == null) {
                return null;
            }
            return right.plus(delta);
        }
        if (left != null && right != null && !left.isClock() && !right.isClock()
                && left.absolute() != null && right.absolute() != null) {
            long value = minus ? left.absolute() - right.absolute() : left.absolute() + right.absolute();
            return WindowBound.absolute(value);
        }
        return null;
    }

    private static Long shiftMillis(WindowBound bound, RexNode node) {
        if (bound != null && !bound.isClock() && bound.absolute() != null) {
            return bound.absolute();
        }
        return intervalMillis(node);
    }

    private static boolean isInstant(String name) {
        return "NOW".equalsIgnoreCase(name)
                || "CURRENT_TIMESTAMP".equalsIgnoreCase(name)
                || "LOCALTIMESTAMP".equalsIgnoreCase(name)
                || "SYSDATE".equalsIgnoreCase(name);
    }

    private static Long literalMillis(RexLiteral literal) {
        if (isNumber(literal) || literal.getTypeName().getFamily() == SqlTypeFamily.INTERVAL_DAY_TIME) {
            return longValue(literal);
        }
        if (SqlTypeName.DATETIME_TYPES.contains(literal.getTypeName())) {
            return epochOf(literal.getValue2());
        }
        return null;
    }

    private static String rateWindowOf(RexNode node) {
        String window = promqlInterval(node);
        return PrometheusSqlOperatorTable.validWindow(window) ? window : null;
    }

    private static String promqlInterval(RexNode node) {
        Long millis = intervalMillis(node);
        return millis == null ? null : promqlDuration(millis);
    }

    private static Long intervalMillis(RexNode node) {
        if (node instanceof RexLiteral literal) {
            if (literal.getTypeName().getFamily() == SqlTypeFamily.INTERVAL_DAY_TIME) {
                return longValue(literal);
            }
            return null;
        }
        if (!(node instanceof RexCall call)) {
            return null;
        }
        if (call.getKind() == SqlKind.CAST && !call.getOperands().isEmpty()) {
            return intervalMillis(call.getOperands().get(0));
        }
        if (call.getOperands().size() != 2) {
            return null;
        }
        if (call.getKind() == SqlKind.TIMES) {
            Long left = intervalMillis(call.getOperands().get(0));
            return left != null ? left : intervalMillis(call.getOperands().get(1));
        }
        if (call.getKind() != SqlKind.MINUS && call.getKind() != SqlKind.PLUS) {
            return null;
        }
        Long left = intervalMillis(call.getOperands().get(0));
        Long right = intervalMillis(call.getOperands().get(1));
        if (left == null || right == null) {
            return left != null ? left : right;
        }
        return call.getKind() == SqlKind.MINUS ? left - right : left + right;
    }

    private static String promqlDuration(long millis) {
        long duration = Math.abs(millis);
        if (duration == 0) {
            return null;
        }
        if (duration % 604_800_000L == 0) {
            return (duration / 604_800_000L) + "w";
        }
        if (duration % 86_400_000L == 0) {
            return (duration / 86_400_000L) + "d";
        }
        if (duration % 3_600_000L == 0) {
            return (duration / 3_600_000L) + "h";
        }
        if (duration % 60_000L == 0) {
            return (duration / 60_000L) + "m";
        }
        if (duration % 1_000L == 0) {
            return (duration / 1_000L) + "s";
        }
        return duration + "ms";
    }

    private static Long epochOf(Object value) {
        if (value instanceof java.util.Calendar calendar) {
            return calendar.getTimeInMillis();
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof TimestampString timestamp) {
            return timestamp.getMillisSinceEpoch();
        }
        if (value instanceof TimestampWithTimeZoneString timestamp) {
            return timestamp.getLocalTimestampString().getMillisSinceEpoch();
        }
        return null;
    }

    private static boolean isTimeKind(SqlKind kind) {
        return kind == SqlKind.EQUALS
                || kind == SqlKind.GREATER_THAN
                || kind == SqlKind.GREATER_THAN_OR_EQUAL
                || kind == SqlKind.LESS_THAN
                || kind == SqlKind.LESS_THAN_OR_EQUAL;
    }

    private static Side side(RexNode node) {
        return new Side(inputRef(node), literal(node));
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

    private static boolean isChar(RexLiteral literal) {
        SqlTypeName typeName = literal.getTypeName();
        return typeName == SqlTypeName.CHAR || typeName == SqlTypeName.VARCHAR;
    }

    private static boolean isNumber(RexLiteral literal) {
        return SqlTypeName.NUMERIC_TYPES.contains(literal.getTypeName());
    }

    private static long longValue(RexLiteral literal) {
        Object value = literal.getValue2();
        if (value instanceof BigDecimal decimal) {
            return decimal.longValue();
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }

    private static final class Side {
        private final RexInputRef ref;
        private final RexLiteral literal;

        private Side(RexInputRef ref, RexLiteral literal) {
            this.ref = ref;
            this.literal = literal;
        }
    }

    private static final class TimeBound {
        private final WindowBound start;
        private final WindowBound end;
        private final String rateWindow;

        private TimeBound(WindowBound start, WindowBound end, String rateWindow) {
            this.start = start;
            this.end = end;
            this.rateWindow = rateWindow;
        }
    }
}
