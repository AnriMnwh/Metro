// A code-free APK that adds 110 launcher entries (activity-alias) in ten icon colours, so the collection and
// scroll benchmarks run against a realistic library. Install: adb install -r benchstub/build/outputs/apk/debug/benchstub-debug.apk
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "app.metro.benchstub"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.metro.benchstub"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
}
