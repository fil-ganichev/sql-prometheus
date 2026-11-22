package org.lokrusta.sqlprometheus.rel;

import java.util.Objects;

/**
 * One edge of a query window. An absolute edge is a timestamp literal.
 * A clock edge is an offset from the execution-time clock, so a cached plan
 * does not freeze {@code NOW()}.
 */
public final class WindowBound {
    public static final String NOW = "now";
    public static final String TODAY = "today";

    private final Long absolute;
    private final String clock;
    private final long offset;

    private WindowBound(Long absolute, String clock, long offset) {
        this.absolute = absolute;
        this.clock = clock;
        this.offset = offset;
    }

    public static WindowBound absolute(long millis) {
        return new WindowBound(millis, null, 0);
    }

    public static WindowBound clock(String clock, long offset) {
        return new WindowBound(null, clock, offset);
    }

    public WindowBound plus(long delta) {
        if (clock != null) {
            return clock(clock, offset + delta);
        }
        return absolute(absolute + delta);
    }

    public boolean isClock() {
        return clock != null;
    }

    public Long absolute() {
        return absolute;
    }

    public String clock() {
        return clock;
    }

    public long offset() {
        return offset;
    }

    public String explain() {
        if (clock == null) {
            return null;
        }
        if (offset == 0) {
            return clock + "+0";
        }
        return offset > 0 ? clock + "+" + offset : clock + offset;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof WindowBound bound)) {
            return false;
        }
        return offset == bound.offset
                && Objects.equals(absolute, bound.absolute)
                && Objects.equals(clock, bound.clock);
    }

    @Override
    public int hashCode() {
        return Objects.hash(absolute, clock, offset);
    }
}
