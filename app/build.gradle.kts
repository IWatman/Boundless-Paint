import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Experimental releases have independent, monotonic Android version codes.
val appVersion = providers.gradleProperty("appVersion").getOrElse("0.10.0-alpha.0")
val parts = requireNotNull(Regex("""(0|[1-9]\d?)\.(0|[1-9]\d?)\.(0|[1-9]\d?)-alpha\.(0|[1-9]\d{0,2})""")
    .matchEntire(appVersion)) { "Expected X.Y.Z-alpha.N" }.groupValues.drop(1).map(String::toInt)
val appVersionCode = ((parts[0] * 100 + parts[1]) * 100 + parts[2]) * 1000 + parts[3]
require(appVersionCode > 0)

// Release signing lives outside the repository: PAINTER_KEYSTORE_PROPERTIES, else ~/.painter/keystore.properties.
val keystorePropertiesFile = file(
    System.getenv("PAINTER_KEYSTORE_PROPERTIES") ?: "${System.getProperty("user.home")}/.painter/keystore.properties",
)
val keystoreProperties: Properties? = if (keystorePropertiesFile.isFile) {
    Properties().apply { keystorePropertiesFile.inputStream().use { load(it) } }
} else {
    null
}

android {
    namespace = "app.painter"
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "app.painter.experimental"
        minSdk = 29
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "UPDATE_REPO", "\"IWatman/Boundless-Paint\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProperties != null) {
            create("release") {
                storeFile = keystorePropertiesFile.parentFile.resolve(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Same key as releases, so a dev build on a device can still take updates from GitHub.
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            // Falls back to an unsigned build when the keystore properties are absent.
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // GPU parity tests read the CPU-generated vectors (core/src/test/resources/vectors/*.json).
    sourceSets["androidTest"].assets.directories.add("../core/src/test/resources")

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.input.motionprediction)
    implementation(libs.play.services.auth)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
