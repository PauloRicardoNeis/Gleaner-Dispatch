package com.gleanerdispatch.api;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageService;
import com.gleanerdispatch.usage.UsageWindow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/usage")
@Validated
public class UsageController {

    /** Body of POST /api/usage/samples. Only windowId and usedPercent are required. */
    public record SampleRequest(
            @NotBlank String windowId,
            @NotNull @DecimalMin("0") @DecimalMax("100") Double usedPercent,
            Instant takenAt,
            Instant resetsAt,
            SampleSource source,
            String note) {
    }

    private final UsageService usage;

    public UsageController(UsageService usage) {
        this.usage = usage;
    }

    @GetMapping("/windows")
    public List<UsageWindow> windows() {
        return usage.windows();
    }

    /** Records one reading. Source defaults to manual. */
    @PostMapping("/samples")
    public ResponseEntity<UsageSample> record(@Valid @RequestBody SampleRequest request) {
        SampleSource source = request.source() != null ? request.source() : SampleSource.MANUAL;
        UsageSample saved = usage.record(new NewUsageSample(
                request.windowId(), request.takenAt(), request.usedPercent(), request.resetsAt(), source, request.note()));
        return ResponseEntity.created(URI.create("/api/usage/windows/" + saved.windowId() + "/samples")).body(saved);
    }

    /** Samples for one window, oldest first. */
    @GetMapping("/windows/{windowId}/samples")
    public List<UsageSample> samples(
            @PathVariable String windowId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
            @RequestParam(defaultValue = "1000") @Min(1) @Max(10000) int limit) {
        return usage.samples(windowId, since, limit);
    }
}
