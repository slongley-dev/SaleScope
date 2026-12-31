import java.net.URI

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.16"
}

val pyaterochkaApiUrl = providers.gradleProperty("salescope.pyaterochkaApiUrl").orNull
    ?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
        val uri = URI.create(value)
        require(uri.scheme == "https" && uri.host != null &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "salescope.pyaterochkaApiUrl must be an HTTPS base URL without credentials, query, or fragment."
        }
        uri.toASCIIString().trimEnd('/') + "/"
    }.orEmpty()

val releaseSigning = listOf(
    "SALESCOPE_KEYSTORE", "SALESCOPE_STORE_PASSWORD", "SALESCOPE_KEY_ALIAS", "SALESCOPE_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull }
require(releaseSigning.values.all { it.isNullOrBlank() } || releaseSigning.values.none { it.isNullOrBlank() }) {
    "Configure all four SALESCOPE_* signing variables."
}

android {
    namespace = "net.slongley.salescope"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "net.slongley.salescope"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PYATEROCHKA_API_URL", "\"$pyaterochkaApiUrl\"")
    }

    if (releaseSigning.values.none { it.isNullOrBlank() }) {
        val release = signingConfigs.create("release") {
            storeFile = file(requireNotNull(releaseSigning["SALESCOPE_KEYSTORE"]))
            storePassword = releaseSigning["SALESCOPE_STORE_PASSWORD"]
            keyAlias = releaseSigning["SALESCOPE_KEY_ALIAS"]
            keyPassword = releaseSigning["SALESCOPE_KEY_PASSWORD"]
        }
        buildTypes.getByName("release").signingConfig = release
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.outputs.single().outputFileName.set("SaleScope.apk")
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    val compose = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(compose)
    androidTestImplementation(compose)
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:3.0.0")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
