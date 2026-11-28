import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** Release signing from WEARCODE_SIGNING (a properties file) or ~/.config/wear-code/signing.properties. */
val releaseSigning: Properties? = (System.getenv("WEARCODE_SIGNING") ?: "${System.getProperty("user.home")}/.config/wear-code/signing.properties")
    .let(::File).takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.leynier.wearcode"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.leynier.wearcode"
        minSdk = 30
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
        // Two apps side by side: "Wear Code" (release, daily use) and "Wear Code Dev" (debug).
        // :mobile uses the same ids and key: the Data Layer only connects matching apps.
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The project's release key when it is set up (CI or ~/.config/wear-code), else the local debug key.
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
    implementation(libs.coroutines.guava)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    // Wear libraries pull an old Fragment; ActivityResult permission requests need 1.3+.
    implementation(libs.fragment.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.expression)
    implementation(libs.wear.complications)
    implementation(libs.wear.remote.interactions)
    implementation(libs.wear.input)
    implementation(libs.work.runtime)
    implementation(libs.concurrent.futures)
    implementation(libs.play.wearable)
    implementation(libs.coroutines.play.services)

    testImplementation(libs.junit)
}
