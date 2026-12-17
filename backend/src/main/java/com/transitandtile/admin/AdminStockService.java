package com.transitandtile.admin;

import com.transitandtile.entity.RoomType;
import com.transitandtile.inventory.InventoryStore;
import com.transitandtile.repository.RoomTypeRepository;
import com.transitandtile.service.RoomInventory;
import java.time.*;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class AdminStockService {
    public record Calendar(long roomId,long version,String timeZone,List<RoomInventory.Night> nights,List<InventoryStore.Block> blocks) {}
    public record StockChange(long roomId,long version,LocalDate effectiveFrom,int units) {}
    public record BlockChange(long version,InventoryStore.Block block) {}

    private final RoomTypeRepository rooms;
    private final RoomInventory ledger;
    private final InventoryStore store;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AuditWriter audit;

    AdminStockService(RoomTypeRepository rooms,RoomInventory ledger,InventoryStore store,JdbcTemplate jdbc,Clock clock,AuditWriter audit) {
        this.rooms=rooms;this.ledger=ledger;this.store=store;this.jdbc=jdbc;this.clock=clock;this.audit=audit;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Calendar calendar(long id,LocalDate from,LocalDate to) {
        validWindow(from,to);
        RoomType room=rooms.findById(id).orElseThrow(()->AdminErrors.missing("Room category"));
        return new Calendar(id,room.getVersion(),room.getHotel().getHotelZone(),ledger.calendar(room,from,to),store.blocks(id,from,to));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public StockChange capacity(long actor,long id,long version,LocalDate day,int units,String reason) {
        var room=lock(id,version);
        if(day==null||day.isBefore(today(room))||day.isAfter(today(room).plusYears(2))||units<1||units>10_000)
            throw AdminErrors.invalid("Choose a date within two years and a positive capacity up to 10,000.");
        var previous=store.periods(id);
        store.setCapacity(id,day,units,actor);
        RoomInventory.Night tight=ledger.tightest(room,day,ledger.latestCommittedEnd(id,day.plusDays(1)));
        requireRoom(tight);
        long next=bump(id,version);
        audit.write(actor,"SET_CAPACITY","ROOM",Long.toString(id),previous,store.periods(id),reason);
        return new StockChange(id,next,day,units);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BlockChange block(long actor,long id,long version,LocalDate from,LocalDate to,int units,String reason) {
        var room=lock(id,version);
        validWindow(from,to);
        if(from.isBefore(today(room))||from.isAfter(today(room).plusYears(2))||units<1||units>10_000)
            throw AdminErrors.invalid("Blocks need a current or future start within two years and a positive room count.");
        var newBlock=store.addBlock(id,from,to,units,reason,actor);
        requireRoom(ledger.tightest(room,from,to));
        long next=bump(id,version);
        audit.write(actor,"CREATE_BLOCK","ROOM",Long.toString(id),null,newBlock,reason);
        return new BlockChange(next,newBlock);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BlockChange release(long actor,long id,long version,String reason) {
        var before=store.find(id);
        if(before==null) throw AdminErrors.missing("Maintenance block");
        var room=lock(before.roomId(),version);
        before=store.find(id);
        if(before.releaseFrom()!=null || !today(room).isBefore(before.end()))
            throw AdminErrors.conflict("This block has already been released or ended.");
        var keepThrough=today(room).isBefore(before.start())?before.start():today(room);
        store.release(id,actor,keepThrough,LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        long next=bump(room.getId(),version);
        var updated=store.find(id);
        audit.write(actor,"RELEASE_BLOCK","ROOM",Long.toString(room.getId()),before,updated,reason);
        return new BlockChange(next,updated);
    }

    private RoomType lock(long id,long version) {
        var room=rooms.findByIdWithLock(id).orElseThrow(()->AdminErrors.missing("Room category"));
        if(room.getVersion()!=version) throw AdminErrors.stale();
        return room;
    }

    private long bump(long id,long version) {
        if(jdbc.update("UPDATE room_type SET version=version+1 WHERE room_type_id=? AND version=?",id,version)!=1)
            throw AdminErrors.stale();
        return version+1;
    }

    private static void requireRoom(RoomInventory.Night night) {
        if(night.free()<0) throw AdminErrors.conflict("On "+night.date()+" this change would leave "
                +(-night.free())+" room(s) short. Existing bookings and blocks were kept.");
    }

    private LocalDate today(RoomType room) { return clock.instant().atZone(ZoneId.of(room.getHotel().getHotelZone())).toLocalDate(); }
    private static void validWindow(LocalDate from,LocalDate to) {
        if(from==null||to==null||!to.isAfter(from)||to.isAfter(from.plusDays(93)))
            throw AdminErrors.invalid("Choose a range of 1–93 nights.");
    }
}
