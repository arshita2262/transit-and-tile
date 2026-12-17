package com.transitandtile.payment;

import java.time.Instant;

/** A provider boundary with only one deliberately local implementation. */
interface GatewayAdapter {
    String MERCHANT="TRANSIT_TILE_LOCAL_TEST";
    String CURRENCY="INR";

    enum Result { CREATED, PROCESSING, FAILED, CAPTURED }
    enum Scenario { APPROVE, DECLINE, DELAY }

    record Intent(String attempt, String order, long minor, String currency) {}
    record Event(String id,String merchant,String attempt,String order,long minor,String currency,Result result,Instant occurredAt) {}
    record RefundReceipt(String merchant,String refund,String order,long minor,String currency,Instant settledAt) {}

    void ensure(Intent intent);
    void simulate(Intent intent, Scenario scenario);
    SandboxSignatures.Envelope signedResult(String attempt);
    RefundReceipt refund(String refund,String order,long minor,String currency);
    java.util.Optional<RefundReceipt> receipt(String refund);
}
