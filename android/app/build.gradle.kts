plugins {
    id("com.android.application")
}

// The native libraries (libSDL2.so, libmain.so) are built by tools/build_android.sh into
// build/jniLibs: libmain.so holds the lifted game, so it is never committed or shared.
android {
    namespace = "com.re3thor.game"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.re3thor.game"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    sourceSets {
        getByName("main") { jniLibs.directories.add(rootProject.file("../build/jniLibs").path) }
    }

    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
