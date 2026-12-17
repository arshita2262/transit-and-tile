package com.transitandtile.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AuditWriter {
    public record Event(long id,long actorId,String action,String resource,String resourceKey,String changes,
                        String reason,String traceId,Instant createdAt) {}
    public record EventPage(List<Event> items,Long nextBefore) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    AuditWriter(JdbcTemplate jdbc,ObjectMapper json,Clock clock) {this.jdbc=jdbc;this.json=json;this.clock=clock;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void write(long actor,String action,String resource,String key,Object previous,Object next,String reason) {
        if(reason==null||reason.isBlank()||reason.length()>300)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A reason of 1–300 characters is required.");
        var change=new LinkedHashMap<String,Object>();
        change.put("before",previous);change.put("after",next);
        try {
            jdbc.update("""
                INSERT INTO audit_log(actor_id,action,resource,resource_key,before_after,reason,trace_id,created_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,actor,action,resource,key,json.writeValueAsString(change),reason.strip(),
                    UUID.randomUUID().toString(),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        } catch(JsonProcessingException invalid) {throw new IllegalStateException("Cannot record staff audit event.",invalid);}
    }

    @Transactional
    public EventPage view(long viewer,Long actor,String resource,LocalDate from,LocalDate to,Long before,int size) {
        if(from==null||to==null||!to.isAfter(from)||to.isAfter(from.plusDays(93))||(before!=null&&before<1)||size<1||size>50
                ||(resource!=null&&!resource.matches("[A-Z_]{1,40}")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid audit filter and a range of at most 93 days.");
        var criteria=new java.util.ArrayList<Object>();
        criteria.add(from.atStartOfDay());criteria.add(to.atStartOfDay());
        StringBuilder sql=new StringBuilder("SELECT * FROM audit_log WHERE created_at>=? AND created_at<?");
        if(actor!=null){sql.append(" AND actor_id=?");criteria.add(actor);}
        if(resource!=null){sql.append(" AND resource=?");criteria.add(resource);}
        if(before!=null){sql.append(" AND audit_id<?");criteria.add(before);}
        sql.append(" ORDER BY audit_id DESC LIMIT ?");
        criteria.add(size+1);
        var result=jdbc.query(sql.toString(),(rs,n)->new Event(rs.getLong("audit_id"),rs.getLong("actor_id"),
                rs.getString("action"),rs.getString("resource"),rs.getString("resource_key"),
                rs.getString("before_after"),rs.getString("reason"),rs.getString("trace_id"),
                rs.getObject("created_at",LocalDateTime.class).toInstant(ZoneOffset.UTC)),criteria.toArray());
        write(viewer,"REVIEW_AUDIT","AUDIT","stream",null,java.util.Map.of("rows",result.size()),"Reviewed the staff audit stream.");
        boolean hasMore=result.size()>size;
        List<Event> items=hasMore?List.copyOf(result.subList(0,size)):result;
        return new EventPage(items,hasMore?items.get(items.size()-1).id():null);
    }
}
