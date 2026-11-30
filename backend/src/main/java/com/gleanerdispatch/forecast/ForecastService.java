package com.gleanerdispatch.forecast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Will predict, for each window, how much is likely to be left at the next reset.
 * A placeholder until milestone 2 so the scheduler already calls it in the right order.
 */
@Service
public class ForecastService {

    private static final Logger log = LoggerFactory.getLogger(ForecastService.class);

    public void refresh() {
        log.debug("Forecast not built yet (milestone 2)");
    }
}
