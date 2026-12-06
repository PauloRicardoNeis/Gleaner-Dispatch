package com.gleanerdispatch.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Makes the web dashboard's page addresses work when the dashboard is served from this app
 * (a jar built with {@code -PwithFrontend}, see frontend/README.md).
 *
 * <p>The dashboard is one HTML file, {@code index.html}; its JavaScript decides which page to
 * show from the address bar. Opening or reloading {@code http://localhost:8080/backlog} asks
 * this server for {@code /backlog}, which is not a file, so each page address is forwarded to
 * {@code /index.html}. {@code /} itself needs nothing: Spring Boot serves a static
 * {@code index.html} there by default.
 *
 * <p>Keep the list in step with the routes in {@code frontend/src/App.tsx}. In a jar built
 * without the dashboard these addresses answer 404, like before.
 */
@Controller
public class SpaForwardController {

    @GetMapping({ "/plans", "/usage", "/forecast", "/backlog", "/backlog/**", "/runs", "/runs/**", "/settings" })
    public String dashboardPage() {
        return "forward:/index.html";
    }
}
