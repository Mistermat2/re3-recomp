plugins {
    id("com.android.application")
}

// The native libraries (libSDL2.so, libmain.so) are built by tools/build_android.sh into
// build/jniLibs: libmain.so holds the lifted game, so it is never committed or shared.
// The same script puts the game's own icon (from the user's GOG install) in build/gameres;
// without it the APK has the drawn icon in res/.
val gameRes = rootProject.file("../build/gameres")
val gameIcon = gameRes.resolve("mipmap-anydpi-v26/ic_game.xml").isFile
// The SHA-256 of the ResidentEvil3.exe the build was lifted from (tools/lift.py writes it): the
// setup screen only accepts that exe.
val exeSha = rootProject.file("../gen/exe.sha256").let { if (it.isFile) it.readText().trim() else "" }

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
        buildConfigField("String", "GAME_EXE_SHA256", "\"$exeSha\"")
        manifestPlaceholders["appIcon"] = if (gameIcon) "@mipmap/ic_game" else "@mipmap/ic_launcher"
        manifestPlaceholders["appRoundIcon"] = if (gameIcon) "@mipmap/ic_game" else "@mipmap/ic_launcher_round"
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(rootProject.file("../build/jniLibs").path)
            if (gameIcon) res.directories.add(gameRes.path)
        }
    }

    buildFeatures { buildConfig = true }

    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
