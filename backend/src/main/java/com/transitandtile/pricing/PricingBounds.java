package com.transitandtile.pricing;

import com.transitandtile.service.StayDateRules;
import java.math.*;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class PricingBounds {
    private final PriceStore store;
    PricingBounds(PriceStore store) {this.store=store;}

    public void checkBase(long room,BigDecimal base) {guard(base,store.active(room));}

    /** A conservative bound across all active periods, excluding discounts (which only lower the result). */
    static void guard(BigDecimal base,List<PricingRule> rules) {
        BigDecimal rate=PriceEngine.money(base);
        BigDecimal fees=BigDecimal.ZERO;
        for(var rule:rules){
            if(rule.kind().base())rate=rate.max(PriceEngine.money(rule.value()));
            if(rule.kind()==PricingRule.Kind.FEE_FIXED)fees=fees.add(PriceEngine.money(rule.value()));
        }
        BigDecimal accommodation=rate.multiply(BigDecimal.valueOf(StayDateRules.MAX_STAY_NIGHTS));
        BigDecimal total=accommodation.add(fees);
        for(var rule:rules){
            if(!rule.kind().tax())continue;
            BigDecimal basis=rule.kind()==PricingRule.Kind.TAX_NET?accommodation:accommodation.add(fees);
            total=total.add(basis.multiply(rule.value()).movePointLeft(2).setScale(2,RoundingMode.HALF_UP));
        }
        if(total.compareTo(PriceEngine.MAX_MONEY)>0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "These rate and charge settings could exceed the supported booking value. Reduce the amounts before publishing.");
    }
}
