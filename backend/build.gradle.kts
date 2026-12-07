plugins {
    java
    id("org.springframework.boot") version "4.1.3"
}

group = "com.gleanerdispatch"
// The one version number of the whole project is kept in ../version.json. The desktop app
// (desktop/tauri.conf.json) reads the same file, so the two can never disagree.
version = (groovy.json.JsonSlurper().parse(file("../version.json")) as Map<*, *>)["version"] as String

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Spring Boot's list of tested library versions, so the starters below need no version numbers
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))

    // REST API (JSON over HTTP) and request validation
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Database: plain SQL through Spring's JdbcClient, schema managed by Flyway, stored in a SQLite file
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")

    // Interactive API docs at http://localhost:8080/swagger-ui.html (also the source for the future TS client)
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.0")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Writes META-INF/build-info.properties into the jar, so GET /api/status can say which version runs.
// The build time is left out: it would change the jar on every build and defeat Gradle's caching.
springBoot {
    buildInfo {
        excludes = setOf("time")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // CI shows only this console output (its reports cannot always be downloaded), so print the
    // whole failure: the message, causes and stack, not just the assertion's line number.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

// `./gradlew bootRun` runs from this folder, so ../config and ../data point at the repo root folders.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    workingDir = projectDir
}

// ---- Optional: put the web dashboard into the jar, so http://localhost:8080/ serves it ----
//
// `./gradlew build -PwithFrontend` runs `npm ci` and `npm run build` in ../frontend (Node must be
// installed) and copies the result, ../frontend/dist, into the jar as static files.
// Without the flag nothing here needs Node: if ../frontend/dist already exists (you ran
// `npm run build` yourself) it is copied as it is, and if it does not, the jar has no dashboard.
// The page addresses (/backlog, ...) are handled by api.SpaForwardController.
val frontendDir = layout.projectDirectory.dir("../frontend")
val withFrontend = providers.gradleProperty("withFrontend").isPresent
val npm = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"

val frontendInstall by tasks.registering(Exec::class) {
    description = "Installs the dashboard's npm packages exactly as listed in package-lock.json."
    workingDir = frontendDir.asFile
    commandLine(npm, "ci")
}

val frontendBuild by tasks.registering(Exec::class) {
    description = "Builds the dashboard into ../frontend/dist."
    dependsOn(frontendInstall)
    workingDir = frontendDir.asFile
    commandLine(npm, "run", "build")
}

tasks.named<ProcessResources>("processResources") {
    if (withFrontend) {
        dependsOn(frontendBuild)
    }
    // A folder that does not exist is simply skipped.
    from(frontendDir.dir("dist")) {
        into("static")
    }
}

// The trimmed Java runtime, jar and config the desktop app bundles: see desktop.gradle.kts.
apply(from = "desktop.gradle.kts")
