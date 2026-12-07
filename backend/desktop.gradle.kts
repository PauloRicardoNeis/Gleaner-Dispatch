// The backend as the desktop app bundles it: a trimmed Java runtime (jlink), the jar and the
// default config, copied to ../desktop/resources. See docs/desktop.md.
//
//   ./gradlew desktopResources -PwithFrontend    builds all three (with the dashboard in the jar)
//   ./gradlew checkDesktopRuntime                 starts the jar on the trimmed runtime and asks it
//                                                 GET /api/status, as CI does on every system
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.TimeUnit

val windows = System.getProperty("os.name").lowercase().contains("windows")
val exe = if (windows) ".exe" else ""
val modulesFile = layout.projectDirectory.file("../desktop/runtime-modules.txt")
val runtimeDir = layout.buildDirectory.dir("desktop/runtime")
val resourcesDir = layout.projectDirectory.dir("../desktop/resources")
val javaHome = the<JavaToolchainService>()
    .launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    .map { it.metadata.installationPath }

fun modules(): List<String> = modulesFile.asFile.readLines()
    .map { it.substringBefore('#').trim() }
    .filter { it.isNotEmpty() }

val desktopRuntime by tasks.registering(Exec::class) {
    group = "desktop"
    description = "Builds the trimmed Java runtime the desktop app bundles, with jlink."
    inputs.file(modulesFile)
    inputs.property("javaVersion", javaHome.map { it.asFile.path })
    outputs.dir(runtimeDir)
    doFirst {
        delete(runtimeDir)
        executable = javaHome.get().file("bin/jlink$exe").asFile.path
        args(
            "--add-modules", modules().joinToString(","),
            "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=zip-6",
            "--output", runtimeDir.get().asFile.path,
        )
    }
}

val desktopResources by tasks.registering(Sync::class) {
    group = "desktop"
    description = "Copies the runtime, the jar and the default config to ../desktop/resources."
    into(resourcesDir)
    from(desktopRuntime) { into("runtime") }
    from(tasks.named("bootJar")) {
        into("backend")
        rename { "gleaner-dispatch.jar" }
    }
    from(layout.projectDirectory.dir("../config")) { into("config") }
}

val checkDesktopRuntime by tasks.registering {
    group = "desktop"
    description = "Starts the bundled jar on the bundled runtime with a throw-away home and checks GET /api/status."
    dependsOn(desktopResources)
    val versionFile = layout.projectDirectory.file("../version.json")
    doLast {
        val resources = resourcesDir.asFile
        val java = resources.resolve("runtime/bin/java$exe")
        check(java.canExecute()) { "no runtime at $java" }
        val home = Files.createTempDirectory("gleaner home ação ").toFile()
        resources.resolve("config").copyRecursively(home.resolve("config"))
        val port = ServerSocket(0).use { it.localPort }
        val log = home.resolve("backend.log")
        val process = ProcessBuilder(java.path, "-jar", resources.resolve("backend/gleaner-dispatch.jar").path)
            .directory(home)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .apply {
                environment().apply {
                    put("GLEANER_HOME", home.path)
                    put("GLEANER_PORT", port.toString())
                    put("GLEANER_EXIT_WHEN_STDIN_CLOSES", "true")
                    // Never read real usage or start real agents from a check.
                    put("GLEANER_COLLECTORS_CLAUDE_ENABLED", "false")
                    put("GLEANER_COLLECTORS_CODEX_ENABLED", "false")
                    put("GLEANER_COLLECTORS_GEMINI_ENABLED", "false")
                    put("GLEANER_DISPATCH_MODE", "dry-run")
                    remove("JAVA_TOOL_OPTIONS")
                    remove("_JAVA_OPTIONS")
                }
            }
            .start()
        try {
            val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(2)).build()
            val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/status")).timeout(Duration.ofSeconds(5)).build()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180)
            var body: String? = null
            while (body == null) {
                check(process.isAlive) { "the backend ended with exit code ${process.exitValue()}:\n${log.readText()}" }
                check(System.nanoTime() < deadline) { "the backend did not answer within 180 s:\n${log.readText()}" }
                try {
                    val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                    if (response.statusCode() == 200) body = response.body()
                } catch (e: java.io.IOException) {
                    Thread.sleep(500)
                }
            }
            @Suppress("UNCHECKED_CAST")
            val status = groovy.json.JsonSlurper().parseText(body) as Map<String, Any?>
            val version = (groovy.json.JsonSlurper().parse(versionFile.asFile) as Map<*, *>)["version"]
            check(status["app"] == "gleaner-dispatch") { "unexpected answer: $body" }
            check(status["version"] == version) { "the jar says version ${status["version"]}, version.json says $version" }
            logger.lifecycle("The backend answered on the bundled runtime: version $version, process ${status["pid"]}.")
            // Closing standard input is how the desktop app stops it: check that it works.
            process.outputStream.close()
            check(process.waitFor(60, TimeUnit.SECONDS)) { "the backend did not stop after its standard input closed" }
            logger.lifecycle("It stopped by itself when its standard input closed (exit code ${process.exitValue()}).")
        } finally {
            if (process.isAlive) {
                process.descendants().forEach { it.destroyForcibly() }
                process.destroyForcibly().waitFor(30, TimeUnit.SECONDS)
            }
            home.deleteRecursively()
        }
    }
}
