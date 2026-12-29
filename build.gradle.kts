plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.2.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()

    intellijPlatform {
        defaultRepositories()
        jetbrainsRuntime()
    }
}

dependencies {
    intellijPlatform {
        // Compile against the first version with the Reworked Terminal API (2025.3).
        // Older IDEs (since 242) use the legacy code path; verifyPlugin checks both ends.
        phpstorm(providers.gradleProperty("platformVersion").get())

        // Terminal plugin for sending files to Claude Code
        bundledPlugin("org.jetbrains.plugins.terminal")

        pluginVerifier()
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }

    // HTTP client for API calls. Kotlin stdlib and coroutines come from the IDE and must not be bundled.
    implementation("com.squareup.okhttp3:okhttp:4.12.0") {
        exclude(group = "org.jetbrains.kotlin")
    }

    // JSON parsing
    implementation("com.google.code.gson:gson:2.10.1")

    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
        vendor.set(JvmVendorSpec.ADOPTIUM)
    }

    compilerOptions {
        // Do not generate bridges for default methods of platform interfaces: they call internal and removed API.
        jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY)
        // The IDE provides the Kotlin stdlib; 2024.2 ships 1.9.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_1_9)
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
        vendor.set(JvmVendorSpec.ADOPTIUM)
    }
}

intellijPlatform {
    buildSearchableOptions = false

    pluginConfiguration {
        name = providers.gradleProperty("pluginName").get()
        version = providers.gradleProperty("pluginVersion").get()

        ideaVersion {
            sinceBuild = "242"
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides {
            // -PverifyIde=<path> checks a local installation, -PverifyVersion=<version> a downloaded one.
            val localIde = providers.gradleProperty("verifyIde").orNull
            val versions = providers.gradleProperty("verifyVersion").orNull
            if (localIde != null) local(localIde)
            versions?.split(",")?.forEach { create("PS", it) }
            if (localIde == null && versions == null) {
                listOf("2024.2.4", "2025.3", "2026.3.2").forEach { create("PS", it) }
            }
        }
    }
}

tasks {
    buildPlugin {
        archiveBaseName.set("claudia")
    }
}
