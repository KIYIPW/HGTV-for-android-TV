plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
    id("com.google.devtools.ksp")
}

val repo = providers.environmentVariable("TV_REPOSITORY").orElse("KIYIPW/HGTV-for-android-TV").get()
require(repo.isEmpty() || repo.matches(Regex("[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+")))
val store = System.getenv("TV_KEYSTORE")
android {
    namespace = "tv.hongg"
    compileSdk = 35
    defaultConfig {
        applicationId = "tv.hongg"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "tv.hongg.ConfigTestRunner"
        versionCode = rootProject.file("version.txt").readText().trim().toInt()
        versionName = "0.1.$versionCode"
        buildConfigField("String", "REPOSITORY", "\"$repo\"")
    }
    if (!store.isNullOrBlank()) {
        signingConfigs.create("privateRelease") {
            storeFile = file(store)
            storePassword = System.getenv("TV_STORE_PASSWORD")
            keyAlias = System.getenv("TV_KEY_ALIAS")
            keyPassword = System.getenv("TV_KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("privateRelease")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets["androidTest"].assets.srcDir(layout.buildDirectory.dir("generated/configFixtures"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true }
    testOptions.unitTests.isIncludeAndroidResources = true
}
kotlin { jvmToolchain(17) }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.datastore:datastore-preferences:1.1.4")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    for (artifact in listOf("exoplayer", "exoplayer-hls", "exoplayer-dash", "ui", "datasource-okhttp")) {
        implementation("androidx.media3:media3-$artifact:1.6.1")
    }
}
