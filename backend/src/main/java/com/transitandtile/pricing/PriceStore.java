package com.transitandtile.pricing;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class PriceStore {
    private static final String RULE = """
        SELECT rule_id,room_type_id,rule_kind,label,starts_on,ends_before,priority,rule_value,coupon_code,
               minimum_nights,supersedes_id,retired_at FROM pricing_rule
        """;
    private final JdbcTemplate jdbc;
    PriceStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    List<PricingRule> forDates(long room, LocalDate start, LocalDate end) {
        return jdbc.query(RULE + " WHERE room_type_id=? AND retired_at IS NULL AND starts_on<? AND ends_before>? ORDER BY rule_id",
                this::row,room,end,start);
    }

    public java.util.Map<Long,List<PricingRule>> batchForDates(List<Long> rooms, LocalDate from, LocalDate until) {
        if(rooms.isEmpty())return java.util.Map.of();
        var rows=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query(
                RULE+" WHERE room_type_id IN (:ids) AND retired_at IS NULL AND starts_on<:until AND ends_before>:from ORDER BY rule_id LIMIT 20001",
                java.util.Map.of("ids",rooms,"from",from,"until",until),this::row);
        if(rows.size()>20_000)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "Too many dated prices to verify. Narrow the dates or destination and retry.");
        return rows.stream().collect(java.util.stream.Collectors.groupingBy(PricingRule::roomId));
    }

    List<PricingRule> all(long room, long before, int size) {
        return jdbc.query(RULE + " WHERE room_type_id=? AND rule_id<? ORDER BY rule_id DESC LIMIT ?",this::row,room,before,size);
    }

    List<PricingRule> active(long room) {
        return jdbc.query(RULE + " WHERE room_type_id=? AND retired_at IS NULL ORDER BY rule_id",this::row,room);
    }

    PricingRule get(long room,long rule) {
        return jdbc.query(RULE + " WHERE room_type_id=? AND rule_id=?",this::row,room,rule).stream().findFirst().orElse(null);
    }

    long insert(PricingRule rule,long staff,LocalDateTime now) {
        var key=new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var query=connection.prepareStatement("""
                INSERT INTO pricing_rule(room_type_id,rule_kind,label,starts_on,ends_before,priority,rule_value,
                                         coupon_code,minimum_nights,created_by,created_at,supersedes_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,Statement.RETURN_GENERATED_KEYS);
            query.setLong(1,rule.roomId()); query.setString(2,rule.kind().name());query.setString(3,rule.label());
            query.setObject(4,rule.from());query.setObject(5,rule.until());query.setInt(6,rule.priority());
            query.setBigDecimal(7,rule.value());query.setString(8,rule.coupon());query.setInt(9,rule.minimumNights());
            query.setLong(10,staff);query.setObject(11,now);query.setObject(12,rule.supersedes(),Types.BIGINT);
            return query;
        },key);
        return key.getKey().longValue();
    }

    void retire(long room,long rule,long staff,LocalDateTime now) {
        jdbc.update("UPDATE pricing_rule SET retired_at=?,retired_by=? WHERE room_type_id=? AND rule_id=? AND retired_at IS NULL",
                now,staff,room,rule);
    }

    private PricingRule row(ResultSet rs,int index) throws SQLException {
        return new PricingRule(rs.getLong(1),rs.getLong(2),PricingRule.Kind.valueOf(rs.getString(3)),rs.getString(4),
                rs.getObject(5,LocalDate.class),rs.getObject(6,LocalDate.class),rs.getInt(7),rs.getBigDecimal(8),
                rs.getString(9),rs.getInt(10),rs.getObject(11,Long.class),rs.getObject(12,LocalDateTime.class)!=null);
    }

    public void freeze(long booking, PriceEngine.Breakdown price) {
        var lines=price.lines();
        jdbc.batchUpdate("""
            INSERT INTO booking_price_line (booking_id,line_number,line_kind,stay_night,label,amount,currency,rule_id)
            VALUES (?,?,?,?,?,?,'INR',?)
            """, new org.springframework.jdbc.core.BatchPreparedStatementSetter() {
                @Override public int getBatchSize() {return lines.size();}
                @Override public void setValues(PreparedStatement sql,int i) throws SQLException {
                    var line=lines.get(i);
                    sql.setLong(1,booking);sql.setInt(2,i+1);sql.setString(3,line.kind().name());sql.setObject(4,line.night());
                    sql.setString(5,line.label());sql.setBigDecimal(6,line.amount());sql.setObject(7,line.ruleId(),Types.BIGINT);
                }
            });
    }

    public PriceEngine.Breakdown saved(long booking,int nights, BigDecimal total) {
        var lines=jdbc.query("""
            SELECT line_kind,stay_night,label,amount,rule_id FROM booking_price_line WHERE booking_id=? ORDER BY line_number
            """,(rs,n)->new PriceEngine.Line(PriceEngine.Kind.valueOf(rs.getString(1)),rs.getObject(2,LocalDate.class),
                rs.getString(3),rs.getBigDecimal(4),rs.getObject(5,Long.class)),booking);
        return lines.isEmpty() ? legacy(nights,total) : PriceEngine.summarize(nights,lines);
    }

    public static PriceEngine.Breakdown legacy(int nights,BigDecimal total) {
        return PriceEngine.summarize(nights,List.of(new PriceEngine.Line(PriceEngine.Kind.LEGACY_TOTAL,null,
                "Historical booking total (breakdown unavailable)",total,null)));
    }
}
