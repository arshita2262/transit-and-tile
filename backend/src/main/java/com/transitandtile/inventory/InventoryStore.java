package com.transitandtile.inventory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryStore {
    public record Period(LocalDate effectiveFrom, int units) {}
    public record Block(long id, long roomId, LocalDate start, LocalDate end, int units, String reason,
            LocalDate releaseFrom, LocalDateTime releasedAt) {
        public LocalDate effectiveEnd() { return releaseFrom == null ? end : releaseFrom; }
    }
    private final JdbcTemplate jdbc;
    public InventoryStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Period> periods(long room) {
        return jdbc.query("SELECT effective_from,units FROM capacity_period WHERE room_type_id=? ORDER BY effective_from",
                (rs,n) -> new Period(rs.getObject(1,LocalDate.class), rs.getInt(2)), room);
    }

    public List<Block> blocks(long room, LocalDate from, LocalDate to) {
        return jdbc.query("""
            SELECT * FROM inventory_block WHERE room_type_id=? AND start_date < ? AND end_date > ?
            ORDER BY start_date, block_id
            """, InventoryStore::block, room, to, from);
    }

    public Block find(long id) {
        return jdbc.query("SELECT * FROM inventory_block WHERE block_id=?", InventoryStore::block, id)
                .stream().findFirst().orElse(null);
    }

    public LocalDate latestBlockEnd(long room) {
        return jdbc.queryForObject("""
            SELECT MAX(CASE WHEN release_from IS NULL THEN end_date ELSE release_from END)
            FROM inventory_block WHERE room_type_id=?
            """, LocalDate.class, room);
    }

    public void setCapacity(long room, LocalDate day, int units, long actor) {
        int changed=jdbc.update("UPDATE capacity_period SET units=?,actor_id=? WHERE room_type_id=? AND effective_from=?",
                units,actor,room,day);
        if (changed==0) jdbc.update("INSERT INTO capacity_period(room_type_id,effective_from,units,actor_id) VALUES (?,?,?,?)",
                room,day,units,actor);
    }

    public Block addBlock(long room, LocalDate start, LocalDate end, int units, String reason, long actor) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps=connection.prepareStatement("""
                INSERT INTO inventory_block(room_type_id,start_date,end_date,units,reason,actor_id)
                VALUES (?,?,?,?,?,?)
                """, new String[]{"block_id"});
            ps.setLong(1,room);
            ps.setObject(2,start);
            ps.setObject(3,end);
            ps.setInt(4,units);
            ps.setString(5,reason);
            ps.setLong(6,actor);
            return ps;
        },key);
        return find(key.getKey().longValue());
    }

    public void release(long block, long actor, LocalDate start, LocalDateTime now) {
        jdbc.update("UPDATE inventory_block SET release_from=?,released_at=?,released_by=? WHERE block_id=?",
                start,now,actor,block);
    }

    private static Block block(ResultSet rs,int ignored) throws SQLException {
        return new Block(rs.getLong("block_id"),rs.getLong("room_type_id"),rs.getObject("start_date",LocalDate.class),
                rs.getObject("end_date",LocalDate.class),rs.getInt("units"),rs.getString("reason"),
                rs.getObject("release_from",LocalDate.class),rs.getObject("released_at",LocalDateTime.class));
    }
}
