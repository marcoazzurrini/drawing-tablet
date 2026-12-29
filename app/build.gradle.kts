plugins { id("com.android.application") }
android {
    namespace = "io.marco.slate"
    compileSdk = 36
    defaultConfig {
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
}
