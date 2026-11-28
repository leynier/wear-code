import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** Release signing from WEARCODE_SIGNING (a properties file) or ~/.config/wear-code/signing.properties. */
val releaseSigning: Properties? = (System.getenv("WEARCODE_SIGNING") ?: "${System.getProperty("user.home")}/.config/wear-code/signing.properties")
    .let(::File).takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.leynier.wearcode.mobile"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Must match the watch app (:app): the Data Layer only connects apps with the same id and key.
        applicationId = "dev.leynier.wearcode"
        minSdk = 28
        targetSdk = 37
        // Release builds from a tag set these (see .github/workflows/release.yml).
        versionCode = System.getenv("WEARCODE_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("WEARCODE_VERSION_NAME") ?: "0.1.0"
    }

    signingConfigs {
        releaseSigning?.let { props ->
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigning != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.play.wearable)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // Bundled model: scanning works offline and without a Play services module download.
    implementation(libs.mlkit.barcode)
}
