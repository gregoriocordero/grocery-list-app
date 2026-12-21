import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.grocerylist"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.gregoriocordero.grocerylist"
        minSdk = 26
        targetSdk = 36
        // Plain literals: F-Droid reads them with a regular expression and never runs this file.
        // The code is major*10000 + minor*100 + patch. It must only grow, or Android refuses the update.
        versionCode = 100
        versionName = "0.1.0"
    }

    // This block is encrypted with a Google key, F-Droid's scanner reports it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            // No R8 yet. No signing config either: the release APK is unsigned until Phase 6b.
            isMinifyEnabled = false
            // Git state would make the APK differ between two builds of the same source.
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// Room writes one JSON per schema version here; commit it with every schema change.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.okhttp)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)
    // Compose UI tests (the test library of the Compose BOM); tests only.
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Runs the in-memory test relay alone: ./gradlew testDebugUnitTest --tests 'app.grocerylist.relay.RelayServeTest' -Prelay.serve=9000
tasks.withType<Test>().configureEach {
    maxParallelForks = 3
    val serve = providers.gradleProperty("relay.serve").orElse("")
    systemProperty("relay.serve", serve.get())
    if (serve.get().isNotEmpty()) testLogging.showStandardStreams = true
}
