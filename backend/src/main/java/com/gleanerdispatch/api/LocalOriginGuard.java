package com.gleanerdispatch.api;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Keeps web pages out of the local API. The backend listens on 127.0.0.1 and has no sign-in, so
 * without this any web site open in a browser on the same computer could send it requests:
 * a form or a {@code fetch} with {@code no-cors} reaches {@code POST /api/tasks/{id}/run-now}
 * without asking first, and a site whose name is made to point at 127.0.0.1 (DNS rebinding)
 * could even read the answers. Two rules:
 *
 * <ul>
 * <li>The {@code Host} header must be one of this computer's own names (by default
 * {@code localhost}, {@code 127.0.0.1}, {@code ::1}; any port). A rebinding site's requests carry
 * its own name.</li>
 * <li>A request that can change something (anything but GET, HEAD and OPTIONS) must not come
 * from another site: when it has an {@code Origin} header, that origin must be the very address
 * the request was sent to (same name and same port as the {@code Host} header), or one of the
 * origins listed in {@code gleaner.api.allowed-origins} (by default Vite's dev server on port
 * 5173). The name alone is not enough: any other program on this computer can serve a page on
 * another localhost port, and such a page is another site. The dashboard, the desktop window
 * and the CLI all pass; the CLI and scripts such as curl send no {@code Origin} at all.</li>
 * </ul>
 *
 * Refused requests get 403 and a one-line reason.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LocalOriginGuard extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    /** A name and a port, as in a Host header or an origin; the port is -1 when none was written. */
    private record Address(String name, int port) {
    }

    private final Set<String> allowedHosts;
    private final Set<String> allowedOrigins;

    public LocalOriginGuard(@Value("${gleaner.api.allowed-hosts:localhost,127.0.0.1,::1}") List<String> allowedHosts,
            @Value("${gleaner.api.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}") List<String> allowedOrigins) {
        this.allowedHosts = allowedHosts.stream().map(LocalOriginGuard::bare).collect(Collectors.toUnmodifiableSet());
        this.allowedOrigins = allowedOrigins.stream().map(LocalOriginGuard::origin)
                .filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Without a Host header (HTTP/1.0) the container's own idea of the server name stands in.
        String host = request.getHeader("Host") != null ? request.getHeader("Host") : request.getServerName();
        String refusal = refusal(request.getMethod(), host, request.getHeader("Origin"));
        if (refusal != null) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("text/plain;charset=UTF-8");
            response.getOutputStream().write((refusal + "\n").getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(request, response);
    }

    /** Why the request is refused, or null when it may go on. */
    String refusal(String method, String host, String origin) {
        if (host == null || !allowedHosts.contains(hostName(host))) {
            return "Refused: this API only answers requests addressed to this computer (localhost or 127.0.0.1).";
        }
        if (origin != null && !SAFE_METHODS.contains(method.toUpperCase(Locale.ROOT)) && !allowedOrigin(origin, host)) {
            return "Refused: a web page from " + origin + " may not change anything here.";
        }
        return null;
    }

    /** True for the origin the request itself was sent to, and for the origins named in the settings. */
    private boolean allowedOrigin(String origin, String host) {
        URI uri = httpOrigin(origin);
        if (uri == null) {
            return false; // includes "null", sent by sandboxed frames and local files
        }
        // A browser writes the port in Origin and in Host alike, or in neither when it is the scheme's own.
        Address from = new Address(bare(uri.getHost()), uri.getPort());
        return from.equals(address(host)) || allowedOrigins.contains(origin(origin));
    }

    /** The origin as a URI when it is an http or https one with a name, else null. */
    private static URI httpOrigin(String origin) {
        try {
            URI uri = new URI(origin.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return uri.getHost() != null && (scheme.equals("http") || scheme.equals("https")) ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** One spelling per origin, for comparing: {@code http://LocalHost:5173/} → {@code http://localhost:5173}; null if it is none. */
    private static String origin(String origin) {
        URI uri = httpOrigin(origin);
        if (uri == null) {
            return null;
        }
        String name = bare(uri.getHost());
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + (name.contains(":") ? "[" + name + "]" : name)
                + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
    }

    /** {@code localhost:8080} → (localhost, 8080); {@code [::1]} → (::1, -1). A port that is no number never matches. */
    private static Address address(String hostHeader) {
        String host = hostHeader.trim();
        int colon = host.startsWith("[") ? host.indexOf(':', Math.max(host.indexOf(']'), 0)) : host.indexOf(':');
        if (colon < 0) {
            return new Address(hostName(host), -1);
        }
        try {
            return new Address(hostName(host), Integer.parseInt(host.substring(colon + 1)));
        } catch (NumberFormatException e) {
            return new Address(hostName(host), Integer.MIN_VALUE);
        }
    }

    /** {@code localhost:8080} → {@code localhost}, {@code [::1]:8080} → {@code ::1}. */
    static String hostName(String hostHeader) {
        String host = hostHeader.trim();
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end < 0 ? host : bare(host.substring(0, end + 1));
        }
        int colon = host.indexOf(':');
        return bare(colon < 0 ? host : host.substring(0, colon));
    }

    private static String bare(String host) {
        String name = host.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("[") && name.endsWith("]")) {
            name = name.substring(1, name.length() - 1);
        }
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }
}
