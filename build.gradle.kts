import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation
import java.util.Properties

plugins {
    id("maven-publish")
    kotlin("multiplatform") version "2.4.21"
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1"
}

group = "de.urbanistic"
version = "1.2.29"

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)

    // The reference dumps in api/ record the public API. `check` fails when it changes.
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
            freeCompilerArgs.add("-Xjdk-release=11")
        }
    }

    js {
        browser {
            // the tests run on Node.js, so that no installed browser is needed
            testTask { enabled = false }
        }
        nodejs {
            testTask {
                useMocha { timeout = "60s" }
            }
        }
        compilerOptions {
            // Point64 and others export Long, which Kotlin/JS only allows when Long is a BigInt.
            target.set("es2015")
            freeCompilerArgs.addAll(
                "-Xes-long-as-bigint",
                "-XXLanguage:+JsAllowLongInExportedDeclarations",
            )
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            testTask { enabled = false }
        }
        nodejs {
            testTask {
                useMocha { timeout = "60s" }
            }
        }
    }

    // Only the native target of the build host, as it has always been.
    val hostOs = System.getProperty("os.name")
    when {
        hostOs == "Mac OS X" -> macosX64("native")
        hostOs == "Linux" -> linuxX64("native")
        hostOs.startsWith("Windows") -> mingwX64("native")
        else -> throw GradleException("Host OS is not supported in Kotlin/Native.")
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.js.ExperimentalJsExport")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
    testLogging {
        events = setOf(TestLogEvent.FAILED, TestLogEvent.PASSED)
        exceptionFormat = TestExceptionFormat.FULL
    }
}

// Publishing needs repro.url, repro.name, repro.user and repro.pw in local.properties.
// Everything else works without that file.
val localProperties = rootProject.file("local.properties")
if (localProperties.exists()) {
    val local = Properties().apply { localProperties.inputStream().use { load(it) } }
    val publishUrl: String? = local.getProperty("repro.url")
    if (publishUrl != null) {
        publishing {
            repositories {
                maven {
                    name = local.getProperty("repro.name")
                    url = uri(publishUrl)
                    credentials(PasswordCredentials::class) {
                        username = local.getProperty("repro.user")
                        password = local.getProperty("repro.pw")
                    }
                }
            }
        }
    }
}
