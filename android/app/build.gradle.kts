plugins { id("com.android.application") }

android {
    namespace = "ch.plum.cabinfactory"
    compileSdk = 35
    ndkVersion = "27.3.13750724"
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "ch.plum.cabinfactory"
        minSdk = 29
        targetSdk = 35
        versionCode = 6
        versionName = "0.1.4"
        ndk { abiFilters += "arm64-v8a" }
        val isLazy = System.getenv("CABINFACTORY_LAZY_JIT") != "0"
        buildConfigField("boolean", "LAZY_JIT", isLazy.toString())
    }
    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = false } }
    val ks = System.getenv("CABINFACTORY_KEYSTORE")
    signingConfigs {
        if (ks != null) create("own") {
            storeFile = file(ks)
            storePassword = System.getenv("CABINFACTORY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("CABINFACTORY_KEY_ALIAS")
            keyPassword = System.getenv("CABINFACTORY_KEY_PASSWORD")
            enableV4Signing = false
        }
    }
    buildTypes {
        getByName("debug") { isDebuggable = true }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (ks != null) "own" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
