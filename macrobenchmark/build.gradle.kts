plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "app.metro.macrobenchmark"
    compileSdk = 37

    defaultConfig {
        minSdk = 33
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

baselineProfile {
    // The RP6 (or the Metro_RP6 emulator) on adb; no Gradle-managed device.
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.junit)
}

// The baselineprofile plugin creates the `benchmarkRelease` variant that measures :app's `benchmarkRelease`
// (release code, signed, profileable). `assembleBenchmark` is the stable entry point used by docs and CI.
tasks.register("assembleBenchmark") {
    group = "build"
    description = "Assembles the macrobenchmark APK for :app's benchmarkRelease build."
    dependsOn("assembleBenchmarkRelease")
}
