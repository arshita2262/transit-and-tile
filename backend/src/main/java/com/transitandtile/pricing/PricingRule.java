package com.transitandtile.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PricingRule(long id, long roomId, Kind kind, String label, LocalDate from, LocalDate until,
                          int priority, BigDecimal value, String coupon, int minimumNights, Long supersedes,
                          boolean retired) {
    public enum Kind {
        DATE_SPECIFIC, SEASON, WEEKEND, WEEKDAY, AUTO_FIXED, AUTO_PERCENT, COUPON_FIXED, COUPON_PERCENT,
        FEE_FIXED, TAX_NET, TAX_NET_AND_FEES;

        boolean base() { return ordinal() <= WEEKDAY.ordinal(); }
        boolean automatic() { return this == AUTO_FIXED || this == AUTO_PERCENT; }
        boolean coupon() { return this == COUPON_FIXED || this == COUPON_PERCENT; }
        boolean percent() { return this == AUTO_PERCENT || this == COUPON_PERCENT || tax(); }
        boolean tax() { return this == TAX_NET || this == TAX_NET_AND_FEES; }

        int baseRank() {
            return switch (this) {
                case DATE_SPECIFIC -> 3;
                case SEASON -> 2;
                case WEEKEND, WEEKDAY -> 1;
                default -> 0;
            };
        }
    }

    boolean on(LocalDate night) { return !retired && !night.isBefore(from) && night.isBefore(until); }

    boolean covers(LocalDate start, LocalDate end, long nights) {
        return on(start) && !end.isAfter(until) && nights >= minimumNights;
    }
}
