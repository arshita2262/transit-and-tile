package com.transitandtile.ops;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** The edge must never forward /internal. Local operators use an independent high-entropy secret. */
@RestController @RequestMapping("/internal")
public class ReleaseOperations {
    private final DataSource source;
    private final String token;
    private final ReleaseSignals signals;
    private final ObjectProvider<RequestMappingHandlerMapping> routes;
    public ReleaseOperations(DataSource source,@Value("${transit.ops.token:}") String token, ReleaseSignals signals,
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> routes){
        this.source=source; this.token=token.strip(); this.signals=signals; this.routes=routes;
    }
    private boolean permitted(HttpServletRequest req){
        String h=req.getHeader("Authorization");
        return Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(req.getRemoteAddr()) &&
            token.length()>=32 && h!=null && MessageDigest.isEqual(("Bearer "+token).getBytes(StandardCharsets.UTF_8),h.getBytes(StandardCharsets.UTF_8));
    }
    private ResponseEntity<?> reply(int status,Object body){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/live") public ResponseEntity<?> live(HttpServletRequest req){
        return permitted(req)?reply(200,Map.of("status","UP")):reply(404,Map.of());
    }
    @GetMapping("/ready") public ResponseEntity<?> ready(HttpServletRequest req){
        if(!permitted(req))return reply(404,Map.of());
        try(var c=source.getConnection()){
            String q=c.getMetaData().getIdentifierQuoteString().trim();
            String table=q+"flyway_schema_history"+q, version=q+"version"+q, success=q+"success"+q;
            try(var s=c.prepareStatement("SELECT 1 FROM "+table+" WHERE "+version+"='9' AND "+success+"=TRUE")){
                s.setQueryTimeout(2);try(var r=s.executeQuery()){if(r.next())return reply(200,Map.of("status","READY"));}
            }
        }catch(SQLException ignored){}
        return reply(503,Map.of("status","NOT_READY"));
    }
    @GetMapping("/metrics") public ResponseEntity<?> metrics(HttpServletRequest req){
        if(!permitted(req))return reply(404,Map.of());
        var values=new TreeMap<String,Object>();
        values.put("requests",signals.requests.sum()); values.put("serverErrors",signals.errors.sum());
        try(var c=source.getConnection()){
            for(var e:Map.of(
                "overdueHolds","SELECT COUNT(*) FROM booking WHERE status='PENDING' AND hold_expires_at<CURRENT_TIMESTAMP",
                "paymentExceptions","SELECT COUNT(*) FROM sandbox_payment_exception WHERE resolved_at IS NULL",
                "dueNotices","SELECT COUNT(*) FROM notification_job WHERE delivery_state='QUEUED' AND next_attempt_at<CURRENT_TIMESTAMP",
                "oldestDueNoticeSeconds","SELECT COALESCE(TIMESTAMPDIFF(SECOND,MIN(next_attempt_at),CURRENT_TIMESTAMP),0) FROM notification_job WHERE delivery_state='QUEUED' AND next_attempt_at<CURRENT_TIMESTAMP").entrySet()){
                try(var s=c.prepareStatement(e.getValue())){s.setQueryTimeout(2);try(var r=s.executeQuery()){r.next();values.put(e.getKey(),r.getLong(1));}}
            }
            if(source instanceof com.zaxxer.hikari.HikariDataSource pool && pool.getHikariPoolMXBean()!=null){
                values.put("poolWaiting",pool.getHikariPoolMXBean().getThreadsAwaitingConnection());
                values.put("poolActive",pool.getHikariPoolMXBean().getActiveConnections());
            }
            return reply(200,values);
        }catch(SQLException unavailable){return reply(503,Map.of("status","UNKNOWN"));}
    }
    @GetMapping("/api-reference") public ResponseEntity<?> reference(HttpServletRequest req){
        if(!permitted(req))return reply(404,Map.of());
        var endpoints=new TreeMap<String,SortedSet<String>>();
        routes.getObject().getHandlerMethods().forEach((mapping,handler)->{
            for(var path:mapping.getPatternValues())if(path.startsWith("/api/")){
                var methods=endpoints.computeIfAbsent(path,x->new TreeSet<>());
                mapping.getMethodsCondition().getMethods().forEach(m->methods.add(m.name()));
            }
        });
        return reply(200,Map.of("type","Spring MVC route inventory","routes",endpoints));
    }
}
