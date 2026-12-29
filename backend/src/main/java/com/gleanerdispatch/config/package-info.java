/**
 * Tools for the files of the config folder that both a person and the app write: an in-place
 * edit of YAML text that keeps comments and layout ({@link com.gleanerdispatch.config.YamlText}),
 * and a write that never leaves half a file ({@link com.gleanerdispatch.config.ConfigFiles}).
 * What each file means is the business of the package that owns it (usage for plans.yaml,
 * backlog for routes.yaml and the task files).
 */
package com.gleanerdispatch.config;
