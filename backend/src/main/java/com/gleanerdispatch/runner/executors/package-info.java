/**
 * One executor per tool. Each implements {@link com.gleanerdispatch.runner.executors.AgentExecutor}.
 * The CLI agents that run on this computer share their flow in
 * {@link com.gleanerdispatch.runner.executors.CliAgentExecutor}; so far these are
 * {@link com.gleanerdispatch.runner.executors.ClaudeCodeExecutor} and
 * {@link com.gleanerdispatch.runner.executors.CodexExecutor}. The cloud agents and plain API
 * calls come later, and until then a job for them fails with "no executor for type X yet".
 */
package com.gleanerdispatch.runner.executors;
