package com.transitandtile.ops;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Only server-generated identifiers and numeric outcomes are allowed in request telemetry. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE)
public class ReleaseSignals extends OncePerRequestFilter {
    private static final Logger log=LoggerFactory.getLogger(ReleaseSignals.class);
    final LongAdder requests=new LongAdder(), errors=new LongAdder();
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        String id=UUID.randomUUID().toString();
        res.setHeader("X-Request-Id",id);
        long start=System.nanoTime();
        boolean failed=true;
        try { chain.doFilter(req,res); failed=false; }
        finally {
            requests.increment();
            if(failed || res.getStatus()>=500){
                errors.increment();
                log.warn("event=request_failed trace={} status={} elapsed_ms={}",id,failed?500:res.getStatus(),
                        (System.nanoTime()-start)/1_000_000);
            }
        }
    }
}
