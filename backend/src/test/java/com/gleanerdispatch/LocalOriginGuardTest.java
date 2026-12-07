package com.gleanerdispatch;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The local API refuses what a web page in a browser could send it: requests addressed to
 * another name (DNS rebinding) and changes from another site. The dashboard, the desktop window,
 * the Vite dev server and the CLI keep working.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class LocalOriginGuardTest {

    @Autowired
    MockMvc mvc;

    @Test
    void aPageFromAnotherSiteCannotPauseOrStartAnything() throws Exception {
        for (String origin : new String[] {"https://evil.example", "http://127.0.0.1.evil.example", "null",
                "file://", "http://localhost.evil.example:8080"}) {
            mvc.perform(post("/api/dispatch/pause").header("Origin", origin))
                    .andExpect(status().isForbidden())
                    .andExpect(content().string(Matchers.startsWith("Refused:")));
            mvc.perform(post("/api/tasks/no-such-task/run-now").header("Origin", origin)
                            .contentType(MediaType.TEXT_PLAIN).content("x"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/dispatch")).andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(false));
    }

    @Test
    void aPageServedByAnotherProgramOnThisComputerCannotChangeAnythingEither() throws Exception {
        // Same name, another port (or another name for this computer): another site, whatever it is called.
        for (String[] pair : new String[][] {{"127.0.0.1:8080", "http://127.0.0.1:3000"},
                {"localhost:8080", "http://localhost:9999"}, {"127.0.0.1:8080", "http://localhost:8080"},
                {"127.0.0.1:8080", "http://127.0.0.1"}, {"localhost:8080", "https://localhost:8443"},
                {"127.0.0.1:8080", "http://localhost:5174"}}) {
            mvc.perform(post("/api/dispatch/pause").header("Host", pair[0]).header("Origin", pair[1]))
                    .andExpect(status().isForbidden())
                    .andExpect(content().string(Matchers.startsWith("Refused:")));
        }
        mvc.perform(get("/api/dispatch")).andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(false));
    }

    @Test
    void aRequestAddressedToAnotherNameIsRefusedEvenToRead() throws Exception {
        for (String host : new String[] {"evil.example", "evil.example:8080", "127.0.0.1.nip.io", "192.168.0.10:8080"}) {
            mvc.perform(get("/api/dispatch").header("Host", host)).andExpect(status().isForbidden());
            mvc.perform(get("/api/tasks").header("Host", host)).andExpect(status().isForbidden());
        }
    }

    @Test
    void theDashboardTheDevServerTheDesktopAndTheCliStillWork() throws Exception {
        // The CLI and curl: no Origin at all.
        mvc.perform(post("/api/dispatch/pause").header("Host", "127.0.0.1:8080")).andExpect(status().isOk());
        mvc.perform(post("/api/dispatch/resume").header("Host", "127.0.0.1:8080")).andExpect(status().isOk());
        // The dashboard or the desktop window on the backend itself, and Vite's dev server.
        // The last two: Vite's dev server, whether it passes its own Host on or the backend's.
        for (String[] pair : new String[][] {{"127.0.0.1:8080", "http://127.0.0.1:8080"},
                {"localhost:8080", "http://localhost:8080"}, {"localhost", "http://localhost"},
                {"[::1]:8080", "http://[::1]:8080"}, {"LOCALHOST:8080", "http://LocalHost:8080"},
                {"localhost:5173", "http://localhost:5173"}, {"127.0.0.1:8080", "http://localhost:5173"}}) {
            mvc.perform(post("/api/dispatch/pause").header("Host", pair[0]).header("Origin", pair[1]))
                    .andExpect(status().isOk());
            mvc.perform(post("/api/dispatch/resume").header("Host", pair[0]).header("Origin", pair[1]))
                    .andExpect(status().isOk());
        }
        // Reading is fine with any Origin; the browser itself keeps the answer from other sites.
        mvc.perform(get("/api/dispatch").header("Origin", "https://evil.example")).andExpect(status().isOk());
    }
}
