plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "2.0.20"
    jacoco
}

android {
    namespace = "com.vanipy.kokok"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vanipy.kokok"
        minSdk = 26
        targetSdk = 34
        versionCode = 15
        versionName = "0.5.2"
        // The instrumented test drives the bundled model on a device; CI's emulator job runs it.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "640m"
            it.maxParallelForks = 1
            // Use Google's Maven Central mirror for Robolectric's runtime framework download.
            it.systemProperty("robolectric.dependency.repo.id", "central-mirror")
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2",
            )
            // A bundle built from resolved artifacts lets tests run without a network.
            val bundle = project.findProperty("robolectricBundleDir") as String?
            if (bundle != null) {
                it.systemProperty(
                    "robolectric.dependency.dir",
                    rootProject.file(bundle).absolutePath,
                )
            }
            // A test that serves HTTPS to the code under test needs the JDK's own TLS provider to
            // read java.net internals; the module system closes that by default and the handshake
            // dies before it starts. Test JVM only: nothing about the shipped app changes.
            it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
            // Robolectric defines the app's classes in its own sandbox classloader, which reports
            // no source location; without this every class a Robolectric test exercises is measured
            // as if it never ran. jdk.internal.* is out because the JDK's loader is not our code.
            it.extensions.configure<org.gradle.testing.jacoco.plugins.JacocoTaskExtension> {
                setIncludeNoLocationClasses(true)
                setExcludes(listOf("jdk.internal.*"))
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            // Off unless a build asks for it: coverage instrumentation changes the debug APK, and
            // the shipped artifact should not carry it. CI's device job passes -PkokokDeviceCoverage.
            if (project.hasProperty("kokokDeviceCoverage")) {
                enableAndroidTestCoverage = true
            }
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.crypto.tink:tink-android:1.13.0")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // The instrumented tests drive real screens: an activity under test, the permission dialog the
    // system owns, and the receivers a phone dispatches. These are the tools that reach them.
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Coverage: every line and branch a JVM can run, measured from the unit tests. The gate itself is
// tools/coverage-gate.py; this only produces the report it reads.
jacoco { toolVersion = "0.8.12" }

// The tooling comes from cacah, our fork of JaCoCo, pinned to the tag v0.8.17-cacah.9 so the
// version a measurement came from can be read back later. It differs from upstream only in three
// filters for bytecode the Kotlin and Compose compilers write and no call site can reach; nothing
// of ours is excluded. https://github.com/irvan-putra/cacah
//
// The agent stays on upstream. Filtering happens when the report is built, in core and report; the
// agent only records probes and applies no filter. The agent cacah publishes on JitPack does not
// instrument this app's own classes - the exec comes back with the library classes and none of
// com.vanipy - so pinning it empties the measurement while the build stays green.
configurations.configureEach {
    if (name.startsWith("jacoco")) {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jacoco" && requested.name != "org.jacoco.agent") {
                useTarget("com.github.irvan-putra.cacah:${requested.name}:v0.8.17-cacah.9")
            }
        }
    }
}

val appClasses = files(
    fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
        include("com/vanipy/kokok/**")
        exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.class")
    },
    fileTree(layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes")) {
        include("com/vanipy/kokok/**")
        exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.class")
    }
)

// Both layouts AGP has used for the unit-test execution data, listed together: an empty
// executionData set makes the report task skip silently, which reads as "nothing to report".
val unitData = fileTree(layout.buildDirectory) {
    include("outputs/unit_test_code_coverage/debugUnitTest/**/*.exec")
    include("jacoco/testDebugUnitTest.exec")
}

// The instrumented run's own measurement, reported on its own. It is not merged into the JVM gate:
// the gate stays exactly as strict as it is, and this shows what a device covered instead of asking
// anyone to believe that a passing test means covered instructions.
tasks.register<JacocoReport>("deviceCoverageReport") {
    // No dependsOn: it reads the execution data the instrumented run already left behind, so it can
    // be asked for on its own without re-running a device.
    classDirectories.setFrom(appClasses)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(
        // What AGP pulls off the device itself: one directory per device, so the pattern is deep.
        fileTree(layout.buildDirectory.dir("outputs/code_coverage/debugAndroidTest/connected")) {
            include("**/*.ec")
        },
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
        // Named explicitly: the default is the task's own name, which is not where anything reads it.
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/deviceCoverage/deviceCoverage.xml"))
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/deviceCoverage/html"))
    }
}

// One report from both places this app is measured: the JVM tests' execution data and the
// instrumented run's, dropped into jacoco-parts by the gate job. This task is what makes the gate
// judge a single figure instead of two: a line a device ran is covered here, and a line neither
// run reached is still named. It depends on no test task, so the gate job can ask for it after
// both runs are already done.
tasks.register<JacocoReport>("mergedCoverageReport") {
    classDirectories.setFrom(appClasses)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(
        fileTree(layout.buildDirectory.dir("jacoco-parts")) { include("*.exec") },
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/merged/merged.xml"))
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/merged/html"))
    }
}

tasks.register<JacocoReport>("jacocoTestReport") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(appClasses)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(
        unitData,
        fileTree(layout.buildDirectory.dir("jacoco-parts")) { include("*.exec") },
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}
