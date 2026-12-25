import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appSigningProperties = providers.gradleProperty("acgtvSigningProperties")
    .orElse(providers.environmentVariable("ACGTV_SIGNING_PROPERTIES")).orNull?.let(::file)
val appSigning = Properties().apply {
    appSigningProperties?.takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.earthpanda.acgtv"
    compileSdk = 36
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.earthpanda.acgtv"
        minSdk = 23
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (appSigningProperties?.isFile == true) create("appRelease") {
            initWith(signingConfigs.getByName("debug"))
            storeFile = file(requireNotNull(appSigning.getProperty("storeFile")))
            appSigning.getProperty("keyAlias")?.let { keyAlias = it }
            appSigning.getProperty("storePassword")?.let { storePassword = it }
            appSigning.getProperty("keyPassword")?.let { keyPassword = it }
        }
    }
    buildTypes {
        getByName("debug") { signingConfigs.findByName("appRelease")?.let { signingConfig = it } }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("appRelease")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

tasks.matching { it.name == "packageRelease" }.configureEach {
    doFirst { check(appSigningProperties?.isFile == true) { "Configure acgtvSigningProperties before creating a release APK." } }
}

dependencies {
    // jsoup uses Java APIs that need backporting on older Android versions.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.leanback:leanback:1.2.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.bumptech.glide:glide:4.16.0")
    implementation("org.jsoup:jsoup:1.23.2")
    implementation("com.liulishuo.okdownload:okdownload:1.0.7")
    implementation("com.liulishuo.okdownload:okhttp:1.0.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.ext:junit-ktx:1.2.1")
}
