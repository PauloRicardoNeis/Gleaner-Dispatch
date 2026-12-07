package com.gleanerdispatch.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

/**
 * Creates the data folder (where the SQLite file lives) before the database connection opens,
 * and takes this process's lock on it (see {@link DataDirectoryLock}), so a second backend on the
 * same folder stops here, before it opens the database or starts the scheduler.
 * SQLite creates the file itself but not missing parent folders.
 * Registered in META-INF/spring.factories so it runs very early, before any beans exist.
 */
public class DataDirectoryInitializer implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        String dataDir = event.getEnvironment().getRequiredProperty("gleaner.data-dir");
        try {
            Files.createDirectories(Path.of(dataDir));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create data folder " + dataDir, e);
        }
        DataDirectoryLock.acquire(Path.of(dataDir));
    }
}
