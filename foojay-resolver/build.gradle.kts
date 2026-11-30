@file:Suppress("UnusedPrivateProperty", "UnstableApiUsage")

import org.gradle.plugin.compatibility.compatibility
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.io.FileNotFoundException

plugins {
    `kotlin-dsl`
    signing
    alias(libs.plugins.plugin.publish)
    alias(libs.plugins.detekt)
    alias(libs.plugins.shadow)
}

group = "org.gradle.toolchains"
val pluginVersion = property("pluginVersion") ?: throw GradleException("`pluginVersion` missing in gradle.properties!")
version = pluginVersion

// This value is used both for toolchain and for configuration attributes
val jvmVersion = 17

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(jvmVersion)
    }
}

// This is a workaround for https://github.com/gradle/gradle/issues/34505
tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        languageVersion = KotlinVersion.KOTLIN_1_8
        apiVersion = KotlinVersion.KOTLIN_1_8
    }
}

tasks.shadowJar {
    addMultiReleaseAttribute = false
    enableAutoRelocation = true
    archiveClassifier = ""
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    minimize()

    // Clean up some of the unwanted files from gson shading
    includeEmptyDirs = false
    exclude("**/module-info.class")
    exclude("META-INF/maven/**")
}

detekt {
    buildUponDefaultConfig = true // preconfigure defaults
    config.setFrom(project.rootProject.file("gradle/detekt.yml"))

    // also check the project build file
    source.from(project.buildFile)
}

dependencies {
    implementation(libs.gson)

    // The Kotlin Gradle plugin resolves Bouncy Castle 1.80.x for its publishing validation tasks,
    // which is affected by GHSA-9pwp-9qqc-pr26 and GHSA-qp49-qgx5-5m26 (fixed in 1.85).
    constraints {
        listOf("bcprov", "bcpkix", "bcpg", "bcutil").forEach {
            "kotlinBouncyCastleConfiguration"("org.bouncycastle:$it-jdk18on:1.85")
        }
    }
}

gradlePlugin {
    vcsUrl = "https://github.com/gradle/foojay-toolchains"
    website = "https://github.com/gradle/foojay-toolchains"

    val discoToolchains by plugins.creating {
        id = "org.gradle.toolchains.foojay-resolver"
        implementationClass = "org.gradle.toolchains.foojay.FoojayToolchainsPlugin"
        displayName = "Foojay Disco API Toolchains Resolver"
        description = "Toolchains resolver using the Foojay Disco API for resolving Java runtimes."
        tags = listOf("gradle", "toolchains")
        compatibility {
            features {
                configurationCache = true
                isolatedProjects = true
            }
        }
    }

    val discoToolchainsConvenience by plugins.creating {
        id = "org.gradle.toolchains.foojay-resolver-convention"
        implementationClass = "org.gradle.toolchains.foojay.FoojayToolchainsConventionPlugin"
        displayName = "Foojay Disco API Toolchains Resolver Convention"
        description = "Toolchains resolver using the Foojay Disco API for resolving Java runtimes. Automatically configures toolchain management."
        tags = listOf("gradle", "toolchains")
        compatibility {
            features {
                configurationCache = true
                isolatedProjects = true
            }
        }
    }

}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            licenses {
                license {
                    name = "The Apache License, Version 2.0"
                    url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                }
            }
        }
    }
    repositories {
        maven {
            url = uri(layout.projectDirectory.dir("repo"))
        }
    }
}

signing {
    useInMemoryPgpKeys(
            // Key ID required when signing with a subkey
            project.providers.environmentVariable("PGP_SIGNING_KEY_ID").orNull,
            project.providers.environmentVariable("PGP_SIGNING_KEY").orNull,
            project.providers.environmentVariable("PGP_SIGNING_KEY_PASSPHRASE").orNull
    )

    setRequired({
        providers.environmentVariable("CI").isPresent
    })
}

testing {
    suites {
        val functionalTest by registering(JvmTestSuite::class) {
            dependencies {
                implementation("org.jetbrains.kotlin:kotlin-test-junit5")
            }
        }
        val test by getting(JvmTestSuite::class) {
            useJUnitJupiter()
            dependencies {
                implementation("org.jetbrains.kotlin:kotlin-test-junit5")
            }
        }
    }
}

gradlePlugin.testSourceSets(sourceSets.getAt("functionalTest"))

tasks.check {
    // Run the functional tests as part of `check`
    dependsOn(testing.suites.named("functionalTest"))
}

val readReleaseNotes by tasks.registering {
    notCompatibleWithConfigurationCache("This task modifies other tasks")
    description = "Ensure we've got some release notes handy"
    doLast {
        val releaseNotesFile = file("release-notes-$version.txt")
        if (!releaseNotesFile.exists()) {
            throw FileNotFoundException("Couldn't find release notes file ${releaseNotesFile.absolutePath}")
        }
        val releaseNotes = releaseNotesFile.readText().trim()
        require(!releaseNotes.isBlank()) { "Release notes file ${releaseNotesFile.absolutePath} is empty" }
        gradlePlugin.plugins["discoToolchains"].description = releaseNotes
        gradlePlugin.plugins["discoToolchainsConvenience"].description = releaseNotes
    }
}

tasks.publishPlugins {
    notCompatibleWithConfigurationCache("This task still has a project reference")
    dependsOn(readReleaseNotes)
}

tasks.check {
    dependsOn(tasks.named("detektMain"), tasks.named("detektTest"), tasks.named("detektFunctionalTest"))
}

configurations.named("shadowRuntimeElements") {
    attributes {
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, jvmVersion)
        attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.STANDARD_JVM))
        attribute(GradlePluginApiVersion.GRADLE_PLUGIN_API_VERSION_ATTRIBUTE, objects.named("7.6"))
    }
}
