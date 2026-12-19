import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.Kotlin2JsCompile
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile

plugins {
    kotlin("multiplatform") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    kotlin("plugin.compose") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.android.kotlin.multiplatform.library") version "9.4.1"
    id("com.android.application") version "9.4.1" apply false
}

group = "io.github.kaboom420"
version = "0.3.0"

kotlin {
    jvmToolchain(21)
    compilerOptions { allWarningsAsErrors.set(true) }
    jvm { compilerOptions.jvmTarget.set(JvmTarget.JVM_21) }
    android {
        namespace = "io.github.kaboom420.replay.shared"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 26
        androidResources.enable = true
        withHostTest {}
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    }
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "replay.js" }
            testTask { useKarma { useChromeHeadless() } }
        }
        binaries.executable()
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "MarketReplayKit"
            isStatic = true
        }
    }

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("disk") {
                withIos()
                group("jvmShared") {
                    withJvm()
                    withAndroidTarget()
                }
            }
            group("portable") {
                withAndroidTarget()
                group("appleWeb") {
                    withIos()
                    withWasmJs()
                }
            }
        }
    }
    sourceSets {
        getByName("androidMain").dependsOn(getByName("jvmSharedMain"))
        getByName("androidMain").dependsOn(getByName("portableMain"))
        getByName("iosMain").dependsOn(getByName("appleWebMain"))
        getByName("iosMain").dependsOn(getByName("diskMain"))
        if (providers.environmentVariable("REPLAY_CHECK_NETWORK").orNull == "1") {
            for (target in listOf("wasmJs", "iosSimulatorArm64", "androidDevice")) {
                getByName("${target}Test").kotlin.apply {
                    srcDir("src/publicNetworkTest/kotlin")
                    srcDir("src/${target}NetworkTest/kotlin")
                }
            }
        }
        commonMain.dependencies {
            implementation("io.github.kaboom420:binance-kmp-connector:0.3.0")
            implementation("io.github.kaboom420:kmp-market-indicators:0.3.0")
            implementation("io.github.kaboom420:compose-market-chart-binance:0.3.0")
            implementation("io.github.kaboom420:compose-market-chart:0.3.0")
            implementation("org.jetbrains.compose.ui:ui:1.13.0")
            implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
            implementation("org.jetbrains.compose.material3:material3:1.13.0")
            implementation("org.jetbrains.compose.components:components-resources:1.13.0")
            implementation("com.composables:icons-lucide:1.1.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.kotlincrypto.hash:sha2:0.8.0")
            implementation("com.squareup.okio:okio:3.15.0")
            implementation("io.ktor:ktor-client-core:3.6.3")
        }
        getByName("jvmSharedMain").dependencies { implementation("io.ktor:ktor-client-okhttp:3.6.3") }
        iosMain.dependencies { implementation("io.ktor:ktor-client-darwin:3.6.3") }
        wasmJsMain.dependencies { implementation("io.ktor:ktor-client-js:3.6.3") }
        jvmMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
        }
        jvmTest.dependencies { implementation("org.jetbrains.compose.ui:ui-test-junit4-desktop:1.13.0") }
        getByName("androidDeviceTest").dependencies { implementation("androidx.test:runner:1.7.0") }
    }
}

compose.resources {
    packageOfResClass = "io.github.kaboom420.replay.resources"
}

val relativeSources = "-Xklib-relative-path-base=${layout.projectDirectory.asFile.absolutePath}"
tasks.withType<KotlinNativeCompile>().configureEach { compilerOptions.freeCompilerArgs.add(relativeSources) }
tasks.withType<Kotlin2JsCompile>().configureEach { compilerOptions.freeCompilerArgs.add(relativeSources) }

compose.desktop {
    application {
        from(kotlin.targets["jvm"])
        mainClass = "io.github.kaboom420.replay.MainKt"
        jvmArgs += listOf("-Xmx3g", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            modules("java.net.http", "java.logging", "java.desktop", "jdk.crypto.ec", "jdk.unsupported")
            packageName = "MarketReplay"
            packageVersion = project.version.toString()
            description = "Replay market history and test trading ideas locally"
            vendor = "KaBoom420"
            linux.iconFile.set(project.file("src/commonMain/composeResources/drawable/app_icon.png"))
        }
    }
}

tasks.register<JavaExec>("prepareHistory") {
    group = "application"
    description = "Download verified public data or check a local cache offline"
    mainClass.set("io.github.kaboom420.replay.Prepare")
    val main = kotlin.targets["jvm"].compilations["main"]
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    maxHeapSize = "3g"
}

// Wasm IR linking has a high peak. Keep both link steps serial during a combined verification build.
tasks.matching { it.name == "compileProductionExecutableKotlinWasmJs" }.configureEach {
    mustRunAfter("compileTestDevelopmentExecutableKotlinWasmJs")
}

// Do not satisfy an explicitly requested public probe with a cached offline result.
val probeNetwork = providers.environmentVariable("REPLAY_CHECK_NETWORK").map { it == "1" }.orElse(false)
tasks.matching { it.name in setOf("jvmTest", "wasmJsBrowserTest", "iosSimulatorArm64Test") }.configureEach {
    inputs.property("publicNetwork", probeNetwork)
    outputs.upToDateWhen { !probeNetwork.get() }
    outputs.doNotCacheIf("Opt-in public market checks") { probeNetwork.get() }
}

tasks.named<Test>("jvmTest") {
    val fixtures = listOf("REPLAY_CHECK_ARCHIVE", "REPLAY_SPEECH_TEST").map { providers.environmentVariable(it) }
    outputs.upToDateWhen { fixtures.none { it.isPresent } }
    outputs.doNotCacheIf("Local archive or speech fixtures") { fixtures.any { it.isPresent } }
    environment("MARKET_REPLAY_HOME", layout.buildDirectory.dir("test-data").get().asFile.absolutePath)
    maxHeapSize = "2g"
    systemProperty("skiko.renderApi", "SOFTWARE")
}
