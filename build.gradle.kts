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
version = "3.0.0"

repositories {
    mavenCentral()
}

// Common tests can't read files on every target, so the files become strings: testText("Lines.txt").
val embedTestData by tasks.registering {
    val files = layout.projectDirectory.dir("src/commonTest/resources")
    val output = layout.buildDirectory.dir("generated/testData")
    inputs.dir(files).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(output)
    doLast {
        val root = files.asFile
        val texts = root.walk().filter { it.isFile }
            .associateBy { it.relativeTo(root).invariantSeparatorsPath }
            .toSortedMap()
        val code = StringBuilder("package clipper2\n\ninternal fun testText(name: String): String = when (name) {\n")
        texts.keys.forEachIndexed { i, name -> code.append("    \"$name\" -> text$i()\n") }
        code.append("    else -> throw IllegalArgumentException(name)\n}\n")
        texts.values.forEachIndexed { i, file ->
            val text = file.readText().replace("\r", "").replace("\\", "\\\\").replace("\"", "\\\"")
            val literal = text.replace("$", "\\$").replace("\n", "\\n")
            code.append("\nprivate fun text$i() = \"$literal\"\n")
        }
        output.get().file("TestText.kt").asFile.writeText(code.toString())
    }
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
        commonTest {
            kotlin.srcDir(embedTestData)
            dependencies {
                implementation(kotlin("test"))
            }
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

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("clipper2-kotlin")
            description.set("Polygon clipping and offsetting: a Kotlin Multiplatform port of Clipper2")
            url.set("https://github.com/urbanistic/clipper2-kotlin")
            licenses {
                license {
                    name.set("BSL-1.0")
                    url.set("https://www.boost.org/LICENSE_1_0.txt")
                }
            }
            scm { url.set("https://github.com/urbanistic/clipper2-kotlin") }
        }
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

ktlint {
    filter {
        exclude { it.file.path.contains("generated") }
    }
}
