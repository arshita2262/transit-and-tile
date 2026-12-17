package com.transitandtile.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class PaymentVerifier {
    record Verified(GatewayAdapter.Event event,String evidence) {}
    private final SandboxSignatures signatures;
    private final ObjectMapper json;
    private final Clock clock;

    PaymentVerifier(SandboxSignatures signatures,ObjectMapper json,Clock clock){
        this.signatures=signatures;this.json=json;this.clock=clock;
    }

    Verified verify(SandboxSignatures.Envelope envelope) {
        // Authenticate bytes before interpreting any claim.
        if(!signatures.authentic(envelope))throw invalid();
        try{
            GatewayAdapter.Event value=json.readerFor(GatewayAdapter.Event.class)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .readValue(envelope.raw());
            if(value==null||value.result()==null||value.occurredAt()==null||value.occurredAt().isAfter(clock.instant().plusSeconds(30))
                    ||!uuid(value.attempt())||!uuid(value.order())||value.minor()<0
                    ||!GatewayAdapter.MERCHANT.equals(value.merchant())||!GatewayAdapter.CURRENCY.equals(value.currency())
                    ||!("local-"+value.attempt()+"-"+value.result().name()).equals(value.id()))throw invalid();
            return new Verified(value,SandboxSignatures.evidence(envelope.raw()));
        }catch(java.io.IOException malformed){throw invalid();}
    }

    private static boolean uuid(String s){return s!=null&&s.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");}
    private static ResponseStatusException invalid(){
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"The local payment result could not be verified.");
    }
}
