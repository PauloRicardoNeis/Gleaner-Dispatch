/**
 * Usage collectors. One {@link com.gleanerdispatch.runner.collectors.ProviderCollector} per
 * provider (Claude, Codex; Gemini is not built yet), each with a list of
 * {@link com.gleanerdispatch.runner.collectors.UsageSource}s tried in priority order.
 * Start reading at {@link com.gleanerdispatch.runner.collectors.CollectorsConfiguration}.
 * Manual entry through the API keeps working next to them.
 */
package com.gleanerdispatch.runner.collectors;
