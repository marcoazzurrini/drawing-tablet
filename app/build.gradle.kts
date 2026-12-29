plugins { id("com.android.application") }
android {
    namespace = "io.marco.slate"
    compileSdk = 36
    buildTypes {
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }
    defaultConfig {
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "0.4"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core:1.15.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
}
