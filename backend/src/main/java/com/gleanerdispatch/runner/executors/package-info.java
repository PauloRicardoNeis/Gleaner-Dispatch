/**
 * One executor per tool. Each implements {@link com.gleanerdispatch.runner.executors.AgentExecutor};
 * so far there is {@link com.gleanerdispatch.runner.executors.ClaudeCodeExecutor}. Codex and
 * the cloud agents come later, and until then a job for them fails with "no executor for type X yet".
 */
package com.gleanerdispatch.runner.executors;
