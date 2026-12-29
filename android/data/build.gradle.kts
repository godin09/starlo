import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

/**
 * Endpoint and key configuration. Priority: environment variable > local.properties > default.
 * Values become BuildConfig fields; they are runtime-overridable in the Settings screen.
 * See MAP_CONFIGURATION.md.
 */
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun config(key: String, default: String): String =
    (System.getenv(key) ?: localProps.getProperty(key) ?: default)
        .replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.visteon.connect.data"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        buildConfigField("String", "MAP_STYLE_URL", "\"${config("MAP_STYLE_URL", "https://tiles.openfreemap.org/styles/dark")}\"")
        buildConfigField("String", "MAP_API_KEY", "\"${config("MAP_API_KEY", "")}\"")
        buildConfigField("String", "GEOCODER_BASE_URL", "\"${config("GEOCODER_BASE_URL", "https://photon.komoot.io")}\"")
        buildConfigField("String", "GEOCODER_API_KEY", "\"${config("GEOCODER_API_KEY", "")}\"")
        buildConfigField("String", "VALHALLA_BASE_URL", "\"${config("VALHALLA_BASE_URL", "https://valhalla1.openstreetmap.de")}\"")
        buildConfigField("String", "VALHALLA_API_KEY", "\"${config("VALHALLA_API_KEY", "")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation(project(":domain"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    api(libs.okhttp) // AppContainer holds the shared client
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
