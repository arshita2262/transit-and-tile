package com.transitandtile.pricing;

import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class PriceEngineTest {
    private final PriceEngine engine=new PriceEngine();
    private final LocalDate friday=LocalDate.of(2028,6,2);
    private final LocalDate monday=friday.plusDays(3);

    @Test void precedenceAcrossAWeekendAndSeasonUsesOneReplacementPerNight() {
        var rules=List.of(
                rule(1,PricingRule.Kind.WEEKDAY,friday,monday,9,"100.00",null),
                rule(2,PricingRule.Kind.WEEKEND,friday,monday,3,"180.00",null),
                rule(3,PricingRule.Kind.SEASON,friday.plusDays(1),monday,1,"240.00",null),
                rule(4,PricingRule.Kind.SEASON,friday.plusDays(1),monday,4,"270.00",null),
                rule(5,PricingRule.Kind.DATE_SPECIFIC,friday.plusDays(2),monday,1,"310.00",null));
        var result=engine.price(new BigDecimal("60"),96,friday,monday,rules,null);
        assertThat(result.lines().stream().map(PriceEngine.Line::ruleId)).containsExactly(1L,4L,5L);
        assertThat(result.total()).isEqualByComparingTo("680.00");
        assertThat(result.currency()).isEqualTo("INR");
    }

    @Test void propertyWeekendDaysDetermineWhichClassCanApply() {
        var rules=List.of(rule(1,PricingRule.Kind.WEEKDAY,friday,monday,5,"100",null),
                rule(2,PricingRule.Kind.WEEKEND,friday,monday,2,"140",null));
        var result=engine.price(new BigDecimal("90"),16,friday,friday.plusDays(2),rules,null);
        assertThat(result.lines().stream().map(PriceEngine.Line::ruleId)).containsExactly(2L,1L);
    }

    @Test void oneCouponReplacesTheAutomaticPromotionAndTaxesRespectTheDeclaredBasis() {
        var rules=List.of(
                rule(1,PricingRule.Kind.AUTO_PERCENT,friday,monday,5,"10",null),
                rule(2,PricingRule.Kind.COUPON_FIXED,friday,monday,10,"10.01","ONE"),
                rule(3,PricingRule.Kind.FEE_FIXED,friday,friday.plusDays(1),1,"5.56",null),
                rule(4,PricingRule.Kind.TAX_NET,friday,friday.plusDays(1),1,"7.125",null),
                rule(5,PricingRule.Kind.TAX_NET_AND_FEES,friday,friday.plusDays(1),1,"2.5",null));
        var result=engine.price(new BigDecimal("100.01"),96,friday,monday,rules,"ONE");
        assertThat(result.discount()).isEqualByComparingTo("10.01");
        assertThat(result.lines().stream().filter(l->l.kind()==PriceEngine.Kind.DISCOUNT)
                .map(l->l.amount().toPlainString())).containsExactly("-3.34","-3.34","-3.33");
        assertThat(result.accommodation()).isEqualByComparingTo("300.03");
        assertThat(result.fees()).isEqualByComparingTo("5.56");
        assertThat(result.taxes()).isEqualByComparingTo("28.05");
        assertThat(result.total()).isEqualByComparingTo("323.63");
        assertThat(engine.price(new BigDecimal("100.01"),96,friday,monday,rules,null).discount()).isEqualByComparingTo("30.00");
        assertThatExceptionOfType(PriceEngine.InvalidCoupon.class)
                .isThrownBy(()->engine.price(BigDecimal.TEN,96,friday,monday,rules,"OUTSIDE"));
    }

    @Test void anOversizedPromotionCannotMakeAccommodationNegative() {
        var result=engine.price(new BigDecimal(".01"),96,friday,monday,
                List.of(rule(1,PricingRule.Kind.AUTO_FIXED,friday,monday,5,"100",null)),null);
        assertThat(result.total()).isEqualByComparingTo("0.00");
        assertThat(result.discount()).isEqualByComparingTo("0.03");
        assertThat(result.fees()).isEqualByComparingTo("0.00");
        assertThat(result.taxes()).isEqualByComparingTo("0.00");
    }

    @Test void aPriceThatCannotBeStoredIsRejectedInsteadOfSilentlyClipped() {
        assertThatExceptionOfType(PriceEngine.InvalidAmount.class)
                .isThrownBy(()->engine.price(PriceEngine.MAX_MONEY,96,friday,monday,List.of(),null));
    }

    private static PricingRule rule(long id,PricingRule.Kind kind,LocalDate from,LocalDate until,int priority,String value,String coupon) {
        return new PricingRule(id,1,kind,kind.name(),from,until,priority,new BigDecimal(value),coupon,1,null,false);
    }
}
