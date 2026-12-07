package com.gleanerdispatch.api;

import java.util.Locale;
import java.util.Set;

/**
 * Which program sent a request, from its {@code X-Gleaner-Client} header. The event log keeps it
 * as the event's actor, so a client can tell its own actions from others': the desktop app only
 * notifies about pauses it did not make itself.
 */
public final class Client {

    /** The request header that names the client. */
    public static final String HEADER = "X-Gleaner-Client";

    private static final Set<String> KNOWN = Set.of("desktop", "dashboard", "cli");

    private Client() {
    }

    /**
     * The client's name: one of {@code desktop}, {@code dashboard} and {@code cli} when the header
     * says so, otherwise {@code api}. Anything else in the header is not stored, so a caller cannot
     * put arbitrary text in the log this way.
     */
    public static String name(String header) {
        if (header == null) {
            return "api";
        }
        String name = header.trim().toLowerCase(Locale.ROOT);
        return KNOWN.contains(name) ? name : "api";
    }
}
