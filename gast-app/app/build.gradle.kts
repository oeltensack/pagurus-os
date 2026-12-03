import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Versionsnummer: GAST_VERSION in version.properties (Workflow baut bei Aenderung ein Release)
val props = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }

android {
    namespace = "de.pagurus.gast"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.pagurus.gast"
        minSdk = 21          // auch alte Tablets (Android 5)
        targetSdk = 35
        versionCode = props.getProperty("GAST_CODE").toInt()
        versionName = props.getProperty("GAST_VERSION")
    }

    // Gleicher fester Schluessel wie die TV-Apps (tv-app/signing/pagurus-tv.jks),
    // damit sich jede Version ueber die alte installieren laesst.
    val ks = System.getenv("TV_KEYSTORE_FILE")?.let { file(it) } ?: rootProject.file("../tv-app/signing/pagurus-tv.jks")
    val ksPass = System.getenv("TV_KEYSTORE_PASS") ?: "pagurus-tv"
    signingConfigs {
        if (ks.exists()) {
            create("release") {
                storeFile = ks
                storePassword = ksPass
                keyAlias = System.getenv("TV_KEY_ALIAS") ?: "pagurus"
                keyPassword = ksPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.zxing:core:3.5.3")
}
