import org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform
import org.gradle.jvm.tasks.Jar

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
    id("org.jetbrains.intellij.platform") version "2.16.0"
    id("org.jetbrains.intellij.platform.settings") version "2.16.0" apply false
}

val localIdePath = providers.gradleProperty("ideaLocalPath")
    .orElse(providers.environmentVariable("IDEA_LOCAL_PATH"))
    .orElse("/Applications/IntelliJ IDEA.app")
val intellijPlatformType = providers.gradleProperty("intellijPlatformType")
    .orElse("IU")
val intellijPlatformVersion = providers.gradleProperty("intellijPlatformVersion")
val pluginVersion = providers.gradleProperty("pluginVersion")
    .orElse("1.0.0")
val ideaSinceBuild = providers.gradleProperty("ideaSinceBuild")
    .orElse("242")
val ideaUntilBuild = providers.gradleProperty("ideaUntilBuild")
    .orElse("253.*")

group = "com.stockplugin"
version = pluginVersion.get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    intellijPlatform {
        intellijPlatformVersion.orNull
            ?.takeIf { it.isNotBlank() }
            ?.let { platformVersion ->
                when (intellijPlatformType.get().uppercase()) {
                    "IC", "COMMUNITY" -> intellijIdeaCommunity(platformVersion)
                    "IU", "ULTIMATE" -> intellijIdeaUltimate(platformVersion)
                    else -> create(intellijPlatformType, platformVersion)
                }
            }
            ?: local(localIdePath)
        testFramework(Platform)
    }

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")
    implementation("io.ktor:ktor-client-core:2.3.7")
    implementation("io.ktor:ktor-client-cio:2.3.7")
    implementation("io.ktor:ktor-client-content-negotiation:2.3.7")
    implementation("io.ktor:ktor-serialization-kotlinx-json:2.3.7")

    testImplementation(kotlin("test"))
}

intellijPlatform {
    pluginConfiguration {
        id = "com.stockplugin.idea-stock"
        name = "Stock Quote Viewer"
        version = pluginVersion.get()
        vendor {
            name = "魏少杰"
        }
        description = """
            A plugin for viewing stock quotes inside IntelliJ IDEA.
            <p>Author: 魏少杰</p>
            <ul>
                <li>Manage a watchlist of favorite stocks</li>
                <li>View real-time prices and change percentages</li>
                <li>View detailed charts (Intraday, Daily/Weekly/Monthly K-Line) powered by ECharts</li>
                <li>Optional OpenAI-compatible cloud AI interpretation for smart watch analysis</li>
                <li>Configurable auto-refresh, color schemes, data mode, timeout, and proxy</li>
            </ul>
        """.trimIndent()
        ideaVersion {
            sinceBuild = ideaSinceBuild.get()
            untilBuild = ideaUntilBuild.get()
        }
    }

    buildSearchableOptions = false
}

tasks.named<Jar>("composedJar") {
    from(sourceSets.main.get().output.resourcesDir)
}
