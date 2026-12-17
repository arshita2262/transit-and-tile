package com.transitandtile.pricing;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;

public final class QuoteTestSupport {
    private QuoteTestSupport() {}

    public static Map<String,Object> reviewed(MockMvc http,ObjectMapper json,MockHttpSession session,String csrf,
                                             Map<String,Object> booking) throws Exception {
        Map<String,Object> cart=new HashMap<>(booking);
        cart.keySet().retainAll(Set.of("roomTypeId","checkIn","checkOut","partySize","coupon"));
        var response=http.perform(post("/api/v1/quotes").session(session).header("X-CSRF-TOKEN",csrf)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(cart))).andReturn().getResponse();
        Map<String,Object> result=new HashMap<>(booking);
        if (response.getStatus()==200) {
            var token=json.readTree(response.getContentAsByteArray()).path("token").asText();
            if(token.isBlank())throw new AssertionError("Valid quote response must include its signature.");
            result.put("quoteToken",token);
        }
        return result;
    }
}
