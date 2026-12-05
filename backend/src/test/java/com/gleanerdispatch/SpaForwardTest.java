package com.gleanerdispatch;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The dashboard's page addresses are forwarded to index.html, and the API is left alone.
 * Only the forward itself is checked, so the test passes without a built frontend.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SpaForwardTest {

    @Autowired
    MockMvc mvc;

    @Test
    void forwardsDashboardPagesToIndexHtml() throws Exception {
        for (String page : new String[] { "/usage", "/forecast", "/backlog", "/backlog/some-task", "/runs", "/settings" }) {
            mvc.perform(get(page)).andExpect(forwardedUrl("/index.html"));
        }
    }

    @Test
    void leavesTheApiAndUnknownAddressesAlone() throws Exception {
        mvc.perform(get("/api/status")).andExpect(status().isOk()).andExpect(forwardedUrl(null));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andExpect(forwardedUrl(null));
        mvc.perform(get("/api/nothing-here")).andExpect(status().isNotFound());
        mvc.perform(get("/no-such-page")).andExpect(status().isNotFound());
    }
}
