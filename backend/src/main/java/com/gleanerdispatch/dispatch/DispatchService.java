package com.gleanerdispatch.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Will match spendable capacity with backlog tasks. A placeholder until milestone 3; it runs
 * nothing, so the app never spends quota on its own yet.
 */
@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    public void dispatch() {
        log.debug("Dispatcher not built yet (milestone 3)");
    }
}
