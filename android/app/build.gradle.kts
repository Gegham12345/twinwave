plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.twinwave"
    compileSdk = 37
    defaultConfig {
        // Only for a developer who still has the matching 0.10 signing key.
        applicationId = if(providers.gradleProperty("legacy010").orNull=="true") "app.twinwave" else "app.twinwave.next"
        minSdk = 31
        targetSdk = 37
        versionCode = 24
        versionName = "0.18"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (providers.gradleProperty("extendedPermissions").orNull == "true") {
        sourceSets.getByName("debug").manifest.srcFile("src/optional/AndroidManifest.xml")
    }
    // Keep offline language switching available when installed as an app bundle too.
    bundle { language { enableSplit = false } }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += setOf("META-INF/INDEX.LIST","META-INF/DEPENDENCIES") }
}
dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui:1.12.0")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
