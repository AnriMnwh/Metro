import java.time.LocalDate
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.baselineprofile)
}

// Versioning (docs/RELEASE.md): the git tag equals versionName, e.g. 2026.12.1, and
// versionCode = (year - 2000) * 100_000 + month * 1_000 + n. Without -PmetroVersion a local build is
// <year>.<month>.999-dev, the highest code of the month, so it installs over that month's releases.
val metroVersion: String = providers.gradleProperty("metroVersion").orNull
    ?: LocalDate.now().let { "${it.year}.${it.monthValue}.999-dev" }
val metroVersionCode: Int = run {
    val calVer = Regex("""(\d{4})\.(\d{1,2})\.(\d{1,3})(-[0-9A-Za-z.-]+)?""").matchEntire(metroVersion)
    if (calVer != null) {
        val (year, month, n) = calVer.destructured.toList().take(3).map(String::toInt)
        require(year >= 2000 && month in 1..12 && n in 1..999) {
            "metroVersion '$metroVersion': year >= 2000, month 1-12 and n 1-999 are required"
        }
        (year - 2000) * 100_000 + month * 1_000 + n
    } else {
        val semVer = Regex("""v?(\d{1,3})\.(\d{1,3})(?:\.(\d{1,3}))?(-[0-9A-Za-z.-]+)?""").matchEntire(metroVersion)
            ?: error("metroVersion '$metroVersion' must look like 2026.12.1 or 0.5")
        val major = semVer.groupValues[1].toInt()
        val minor = semVer.groupValues[2].toInt()
        val patch = semVer.groupValues[3].toIntOrNull() ?: 0
        (major * 10_000 + minor * 100 + patch).coerceAtLeast(1)
    }
}

// Signing: one key for every build type, because one applicationId is shared by local and Obtainium installs.
// Point METRO_KEYSTORE_PROPERTIES at a properties file (or place a gitignored keystore.properties at repo root).
// When no file exists, debug keeps the default debug key and release stays unsigned.
val keystorePropertiesFile: File = providers.environmentVariable("METRO_KEYSTORE_PROPERTIES").orNull
    ?.let(::file)
    ?: rootProject.file("keystore.properties")
val keystoreProperties: Properties? = keystorePropertiesFile.takeIf { it.isFile }?.let { f ->
    Properties().apply { f.inputStream().use(::load) }
}

android {
    namespace = "app.metro.launcher"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // One small JNI library (src/main/cpp): sched_setaffinity for the UI thread, see system/UiCoreAffinity.kt.
    ndkVersion = "29.0.14206865"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "4.1.2" } }

    defaultConfig {
        applicationId = "app.metro.launcher"
        minSdk = 33
        targetSdk = 37
        versionCode = metroVersionCode
        versionName = metroVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" } // the RP6 and the Apple-silicon emulator
    }

    signingConfigs {
        if (keystoreProperties != null) {
            create("metroRelease") {
                // storeFile may be relative to the properties file.
                storeFile = keystorePropertiesFile.parentFile.resolve(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    val releaseSigning = signingConfigs.findByName("metroRelease")

    buildTypes {
        debug {
            if (releaseSigning != null) signingConfig = releaseSigning
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseSigning
        }
        // The androidx.baselineprofile plugin derives `benchmarkRelease` (measured by :macrobenchmark) and
        // `nonMinifiedRelease` (profile generation) from release. Declared here so both carry the Metro key when it
        // exists and the debug key otherwise, and therefore always install over the local build.
        create("benchmarkRelease") {
            initWith(getByName("release"))
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            isDebuggable = false
        }
        create("nonMinifiedRelease") {
            initWith(getByName("release"))
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

baselineProfile {
    // Generated on a device by `./gradlew :app:generateBaselineProfile` (docs/PERF.md) and committed.
    automaticGenerationDuringBuild = false
    saveInSrc = true
    mergeIntoMain = true
}

dependencies {
    implementation(project(":core"))
    implementation(project(":phone"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    baselineProfile(project(":macrobenchmark"))
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kxml2)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
