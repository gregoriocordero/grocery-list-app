import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing comes only from these env vars. There is no fallback to the debug key.
// Without them the release APK is unsigned, as F-Droid needs.
val releaseSigningVars = listOf("RELEASE_KEYSTORE_FILE", "RELEASE_KEYSTORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")
val missingReleaseVars = releaseSigningVars.filter { System.getenv(it).isNullOrEmpty() }

android {
    namespace = "app.grocerylist"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.gregoriocordero.grocerylist"
        minSdk = 26
        targetSdk = 36
        // Plain literals: F-Droid reads them with a regular expression and never runs this file.
        // The code is major*10000 + minor*100 + patch. It must only grow, or Android refuses the update.
        versionCode = 302
        versionName = "0.3.2"
    }

    // This block is encrypted with a Google key, F-Droid's scanner reports it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (missingReleaseVars.isEmpty()) {
            create("release") {
                storeFile = file(System.getenv("RELEASE_KEYSTORE_FILE"))
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // No R8 yet.
            isMinifyEnabled = false
            // Git state would make the APK differ between two builds of the same source.
            vcsInfo.include = false
            if (missingReleaseVars.isEmpty()) signingConfig = signingConfigs.getByName("release")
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

// The store changelogs (fastlane/metadata, one text per version code and language) go into the APK as assets, for the
// What's new dialog (update/WhatsNew.kt). Only the .txt files: the store pictures stay out.
abstract class ChangelogAssets : DefaultTask() {
    @get:InputDirectory
    abstract val source: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copyTexts() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for (locale in listOf("en-US", "it-IT")) {
            val files = source.get().asFile.resolve("$locale/changelogs").listFiles { f -> f.name.endsWith(".txt") }
                ?: throw GradleException("No changelogs for $locale")
            val target = out.resolve("changelogs/$locale").apply { mkdirs() }
            files.forEach { it.copyTo(target.resolve(it.name)) }
        }
    }
}

val changelogAssets = tasks.register<ChangelogAssets>("changelogAssets") {
    source.set(rootProject.layout.projectDirectory.dir("fastlane/metadata/android"))
    outputDir.set(layout.buildDirectory.dir("generated/changelogAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(changelogAssets, ChangelogAssets::outputDir)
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
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    // Video is not used; camera-video needs guava, which is not in the offline cache and is not allowed here.
    implementation(libs.androidx.camera.view) { exclude(group = "androidx.camera", module = "camera-video") }
    implementation(libs.zxing.core)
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
    systemProperty("relay.control", providers.gradleProperty("relay.control").orElse("").get())
    if (serve.get().isNotEmpty()) testLogging.showStandardStreams = true
}
