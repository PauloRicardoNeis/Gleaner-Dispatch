package com.gleanerdispatch.usage;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.gleanerdispatch.store.UsageSampleRepository;
import com.gleanerdispatch.store.UsageWindowRepository;

/** Records and reads usage samples. The only way samples get into the database. */
@Service
public class UsageService {

    private final UsageWindowRepository windows;
    private final UsageSampleRepository samples;
    private final Clock clock;

    public UsageService(UsageWindowRepository windows, UsageSampleRepository samples, Clock clock) {
        this.windows = windows;
        this.samples = samples;
        this.clock = clock;
    }

    public UsageSample record(NewUsageSample sample) {
        if (windows.findById(sample.windowId()).isEmpty()) {
            throw new UnknownWindowException(sample.windowId());
        }
        if (sample.usedPercent() < 0 || sample.usedPercent() > 100) {
            throw new IllegalArgumentException("usedPercent must be between 0 and 100, got " + sample.usedPercent());
        }
        // The database keeps millisecond precision, so the returned sample matches what a later read gives.
        Instant takenAt = (sample.takenAt() != null ? sample.takenAt() : clock.instant()).truncatedTo(ChronoUnit.MILLIS);
        NewUsageSample toStore = new NewUsageSample(
                sample.windowId(), takenAt, sample.usedPercent(), sample.resetsAt(), sample.source(), sample.note());
        long id = samples.insert(toStore);
        return new UsageSample(id, toStore.windowId(), takenAt, toStore.usedPercent(),
                toStore.resetsAt(), toStore.source(), toStore.note());
    }

    /** Samples for one window, oldest first, optionally only those taken at or after {@code since}. */
    public List<UsageSample> samples(String windowId, Instant since, int limit) {
        if (windows.findById(windowId).isEmpty()) {
            throw new UnknownWindowException(windowId);
        }
        return samples.findByWindow(windowId, since, limit);
    }

    public Optional<UsageSample> latest(String windowId) {
        return samples.findLatest(windowId);
    }

    public List<UsageWindow> windows() {
        return windows.findAll();
    }
}
