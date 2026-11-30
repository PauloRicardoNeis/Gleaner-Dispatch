/**
 * The {@code gleaner} command line: a thin client that talks HTTP to the running backend.
 * It never opens the database and never starts Spring, so every command answers quickly.
 * {@link com.gleanerdispatch.cli.GleanerCli} is the way in; docs/cli.md lists every command.
 */
package com.gleanerdispatch.cli;
