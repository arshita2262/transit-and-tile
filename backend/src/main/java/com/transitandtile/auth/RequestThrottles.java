package com.transitandtile.auth;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Single-instance bounded limiter. Use a shared store before adding replicas. */
@Component
public class RequestThrottles {
    private record Window(long start, int count) {}
    private final Clock clock;
    private final Map<String, Window> windows = new LinkedHashMap<>();
    RequestThrottles(Clock clock) { this.clock = clock; }

    public synchronized void use(String key, int maximum, long seconds) {
        long now = clock.instant().getEpochSecond();
        Window previous = windows.get(key);
        if (previous == null || now >= previous.start + seconds) {
            if (windows.size() >= 20_000 && previous == null) {
                windows.entrySet().removeIf(entry -> entry.getValue().start <= now - 3600);
                if (windows.size() >= 20_000) limit();
            }
            windows.put(key, new Window(now, 1));
            return;
        }
        if (previous.count >= maximum) limit();
        windows.put(key, new Window(previous.start, previous.count + 1));
    }

    private static void limit() {
        throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.");
    }
}
