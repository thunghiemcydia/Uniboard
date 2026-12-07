plugins {
    id("com.android.application")
    id("dev.detekt")
}

detekt {
    toolVersion = "2.0.0-alpha.7"
    // Keep first-time adoption report-only: legacy style findings are visible in
    // the Detekt report without making normal Android builds fail.
    ignoreFailures = true
}

val releaseStoreFile = providers.environmentVariable("UNIBOARD_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("UNIBOARD_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("UNIBOARD_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("UNIBOARD_RELEASE_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.vi.keyboa"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.vi.keyboa"
        minSdk = 26
        targetSdk = 37
        versionCode = 32
        versionName = "1.31"
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

