package com.gleanerdispatch.api;

import java.time.Instant;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Read-only view of the forecasts: the latest per window, and one window's history. */
@RestController
@Validated
public class ForecastController {

    private final ForecastService forecasts;

    public ForecastController(ForecastService forecasts) {
        this.forecasts = forecasts;
    }

    /** The newest forecast of every window that has one, ordered by window id. */
    @GetMapping("/api/forecasts")
    public List<Forecast> latest() {
        return forecasts.latestForAllWindows();
    }

    /** Forecast history for one window, oldest first. Scored rows carry {@code actualLeftover}. */
    @GetMapping("/api/usage/windows/{windowId}/forecasts")
    public List<Forecast> history(
            @PathVariable String windowId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
            @RequestParam(defaultValue = "1000") @Min(1) @Max(10000) int limit) {
        return forecasts.history(windowId, since, limit);
    }
}
