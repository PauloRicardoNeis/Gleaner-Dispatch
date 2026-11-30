package com.gleanerdispatch.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;

/**
 * Supplies a {@link RunLauncher} that starts nothing when the app has no real one. The app
 * has one ({@link RunnerRunLauncher}), so this is only a safety net: it takes over if that
 * bean is ever removed or switched off, and live mode then records "runner not connected"
 * instead of failing to start. It is listed in {@code META-INF/spring/...AutoConfiguration.imports} so that Spring looks at it
 * after all the app's own beans: any other {@code RunLauncher} bean wins.
 */
@AutoConfiguration
public class RunLauncherFallbackConfiguration {

    /** Why the fallback launcher refuses; this text ends up as the decision's reason. */
    public static final String NOT_CONNECTED = "runner not connected";

    @Bean
    @ConditionalOnMissingBean(RunLauncher.class)
    RunLauncher notConnectedRunLauncher() {
        return new NotConnected();
    }

    /**
     * Never busy, and refuses every launch, so live mode without a runner records
     * "skipped: runner not connected" for each task it would have started.
     */
    static final class NotConnected implements RunLauncher {

        private static final Logger log = LoggerFactory.getLogger(NotConnected.class);

        @Override
        public boolean isPlanBusy(String planId) {
            return false;
        }

        @Override
        public void launch(Task task, Executor executor) {
            log.warn("Live dispatch chose task '{}' for executor '{}', but no runner is connected; nothing was started",
                    task.id(), executor.id());
            throw new IllegalStateException(NOT_CONNECTED);
        }
    }
}
