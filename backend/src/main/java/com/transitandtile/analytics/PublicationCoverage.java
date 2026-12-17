package com.transitandtile.analytics;

import java.time.*;
import java.util.*;

final class PublicationCoverage {
    enum State { OPEN, CLOSED, ABSENT, UNKNOWN }
    record Change(boolean property,long id,Instant at,boolean creation,Boolean active) {}
    private record History(NavigableMap<Instant,State> changes,State before) {}
    private final Map<Long,History> properties;
    private final Map<Long,History> categories;

    PublicationCoverage(List<OccupancyReport.Room> rooms,List<Change> changes){
        Map<Long,List<Change>> byProperty=new HashMap<>(),byCategory=new HashMap<>();
        for(var event:changes)(event.property?byProperty:byCategory)
                .computeIfAbsent(event.id,id->new ArrayList<>()).add(event);
        properties=new HashMap<>();categories=new HashMap<>();
        for(var room:rooms){
            properties.computeIfAbsent(room.hotel(),id->timeline(byProperty.getOrDefault(id,List.of()),room.hotelOpen()));
            categories.put(room.id(),timeline(byCategory.getOrDefault(room.id(),List.of()),room.roomOpen()));
        }
    }

    private static History timeline(List<Change> events,boolean current){
        var times=new TreeMap<Instant,State>();
        boolean first=true;State before=State.UNKNOWN;
        for(var change:events){
            if(first){if(change.creation)before=State.ABSENT;first=false;}
            times.put(change.at,change.active==null?State.UNKNOWN:change.active?State.OPEN:State.CLOSED);
        }
        if(!times.isEmpty()&&times.lastEntry().getValue()!=(current?State.OPEN:State.CLOSED))
            times.put(times.lastKey(),State.UNKNOWN);
        return new History(times,before);
    }

    /**
     * A historical room-night counts as offered if both catalogue levels were open together
     * during that property-local day. A later hide never rewrites an earlier night's stock.
     */
    State night(OccupancyReport.Room room,Instant from,Instant until){
        var property=properties.get(room.hotel());var category=categories.get(room.id());
        var points=new TreeSet<Instant>();points.add(from);
        points.addAll(property.changes.subMap(from,false,until,false).keySet());
        points.addAll(category.changes.subMap(from,false,until,false).keySet());
        boolean missing=false,existed=false;
        for(Instant at:points){
            State hotel=at(property,at),roomState=at(category,at);
            if(hotel==State.ABSENT||roomState==State.ABSENT)continue;
            existed=true;
            if(hotel==State.OPEN&&roomState==State.OPEN)return State.OPEN;
            if(hotel!=State.CLOSED&&roomState!=State.CLOSED)missing=true;
        }
        if(!existed)return State.ABSENT;
        return missing?State.UNKNOWN:State.CLOSED;
    }

    private static State at(History history,Instant time){
        var point=history.changes.floorEntry(time);return point==null?history.before:point.getValue();
    }
}
