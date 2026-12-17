package com.transitandtile.ops;
import jakarta.servlet.http.HttpServletRequest;
public final class RatePeer{
    private RatePeer(){}
    public static String of(HttpServletRequest req){
        Object edge=req.getAttribute("transit.edge.peer");
        return edge instanceof String ip?ip:req.getRemoteAddr();
    }
}
