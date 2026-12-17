package com.transitandtile.ops;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
/** Preserve network-based rate limits without trusting generic forwarded headers. */
@Component @Profile({"prod","rehearsal"})
class EdgePeer extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse s,FilterChain chain)throws ServletException,IOException{
        if(Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(r.getRemoteAddr())){
            String ip=r.getHeader("X-Transit-Peer");
            if(ip!=null && ip.length()<=45 && ip.matches("[a-fA-F0-9:.]+"))r.setAttribute("transit.edge.peer",ip);
        }
        chain.doFilter(r,s);
    }
}
