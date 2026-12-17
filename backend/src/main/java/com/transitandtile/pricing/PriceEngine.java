package com.transitandtile.pricing;

import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class PriceEngine {
    public static final BigDecimal MAX_MONEY = new BigDecimal("999999999999.99");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    public enum Kind { NIGHT, DISCOUNT, FEE, TAX, LEGACY_TOTAL }
    public record Line(Kind kind, LocalDate night, String label, BigDecimal amount, Long ruleId) {}
    public record Breakdown(String currency, int rooms, int nights, boolean legacy, List<Line> lines,
                            BigDecimal accommodation, BigDecimal discount, BigDecimal fees, BigDecimal taxes, BigDecimal total) {}

    public static final class InvalidCoupon extends RuntimeException {
        public InvalidCoupon() { super("That coupon isn’t available for these dates and room category."); }
    }
    public static final class InvalidAmount extends RuntimeException {
        public InvalidAmount() { super("This price cannot be represented. Ask staff to review the room’s rates."); }
    }

    private static final Comparator<PricingRule> PRIORITY = Comparator.comparingInt(PricingRule::priority)
            .thenComparing((a,b) -> Long.compare(b.id(), a.id()));
    private static final Comparator<PricingRule> BASE = Comparator
            .comparingInt((PricingRule r) -> r.kind().baseRank()).thenComparing(PRIORITY);

    public Breakdown price(BigDecimal base, int weekends, LocalDate start, LocalDate end,
                           List<PricingRule> rules, String coupon) {
        long nights = ChronoUnit.DAYS.between(start, end);
        if (nights < 1 || nights > com.transitandtile.service.StayDateRules.MAX_STAY_NIGHTS) throw new IllegalArgumentException("Invalid pricing date interval.");
        var lines = new ArrayList<Line>();
        var eligible = rules.stream().filter(r->r.covers(start,end,nights)).toList();
        var arrivalCharges = rules.stream().filter(r->r.on(start) && (r.kind().tax() || r.kind()==PricingRule.Kind.FEE_FIXED)).toList();
        BigDecimal accommodation = ZERO;
        for (LocalDate night = start; night.isBefore(end); night=night.plusDays(1)) {
            final LocalDate day = night;
            boolean weekend = (weekends & (1 << (day.getDayOfWeek().getValue() - 1))) != 0;
            var chosen = rules.stream().filter(r -> r.kind().base() && r.on(day)
                    && (r.kind() != PricingRule.Kind.WEEKEND || weekend)
                    && (r.kind() != PricingRule.Kind.WEEKDAY || !weekend)).max(BASE).orElse(null);
            BigDecimal amount = money(chosen == null ? base : chosen.value());
            accommodation = accommodation.add(amount);
            lines.add(new Line(Kind.NIGHT,day,chosen == null ? "Category base rate" : chosen.label(),amount,
                    chosen == null ? null : chosen.id()));
        }
        var promotion = eligible.stream().filter(r -> coupon == null ? r.kind().automatic()
                : r.kind().coupon() && coupon.equals(r.coupon())).max(PRIORITY).orElse(null);
        if (coupon != null && promotion == null) throw new InvalidCoupon();
        BigDecimal discount = promotion == null ? ZERO : money(promotion.kind().percent()
                ? accommodation.multiply(promotion.value()).movePointLeft(2) : promotion.value()).min(accommodation);

        if (discount.signum() > 0) {
            BigDecimal remainingDiscount = discount;
            BigDecimal remainingBase = accommodation;
            for (int i=0; i<nights; i++) {
                var night = lines.get(i);
                remainingBase = remainingBase.subtract(night.amount());
                var ceiling = night.amount().min(remainingDiscount);
                var floor = remainingDiscount.subtract(remainingBase).max(ZERO);
                BigDecimal portion = i==nights-1 ? remainingDiscount : discount.multiply(night.amount())
                        .divide(accommodation, 2, RoundingMode.HALF_UP).max(floor).min(ceiling);
                if (portion.signum()>0) lines.add(new Line(Kind.DISCOUNT,night.night(),promotion.label(),portion.negate(),promotion.id()));
                remainingDiscount = remainingDiscount.subtract(portion);
            }
        }

        BigDecimal net = accommodation.subtract(discount);
        BigDecimal fees = ZERO;
        for (var rule : arrivalCharges) {
            if (rule.kind() != PricingRule.Kind.FEE_FIXED) continue;
            BigDecimal fee = money(rule.value());
            fees = fees.add(fee);
            lines.add(new Line(Kind.FEE,null,rule.label(),fee,rule.id()));
        }
        for (var rule : arrivalCharges) {
            if (!rule.kind().tax()) continue;
            BigDecimal baseTax = rule.kind() == PricingRule.Kind.TAX_NET ? net : net.add(fees);
            lines.add(new Line(Kind.TAX,null,rule.label(),
                    money(baseTax.multiply(rule.value()).movePointLeft(2)),rule.id()));
        }
        return summarize((int)nights, lines);
    }

    public static Breakdown summarize(int nights, List<Line> lines) {
        BigDecimal total=ZERO, room=ZERO, discount=ZERO, fees=ZERO, taxes=ZERO;
        boolean legacy=false;
        for (var line:lines) {
            switch (line.kind()) {
                case NIGHT -> room=room.add(line.amount());
                case DISCOUNT -> discount=discount.subtract(line.amount());
                case FEE -> fees=fees.add(line.amount());
                case TAX -> taxes=taxes.add(line.amount());
                case LEGACY_TOTAL -> legacy=true;
            }
            total=total.add(line.amount());
        }
        if (total.signum()<0) throw new InvalidAmount();
        money(total);
        money(room);
        return new Breakdown("INR",1,nights,legacy,List.copyOf(lines),legacy ? null : room,legacy ? null : discount,
                legacy ? null : fees,legacy ? null : taxes,total);
    }

    static BigDecimal money(BigDecimal amount) {
        if (amount == null || amount.signum()<0) throw new InvalidAmount();
        BigDecimal result = amount.setScale(2, RoundingMode.HALF_UP);
        if (result.compareTo(MAX_MONEY)>0) throw new InvalidAmount();
        return result;
    }
}
