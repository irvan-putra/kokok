plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "2.0.20"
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
        }
    }

    buildFeatures {
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.crypto.tink:tink-android:1.13.0")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
