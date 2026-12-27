plugins {
    id("com.android.application")
}

val appVersion = "3.2.0"

android {
    namespace = "com.sirspacepickle.plexrefresh"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sirspacepickle.plexrefresh"
        minSdk = 21
        // 34, not 35: targeting 35 forces edge-to-edge drawing, which the hand-built layout doesn't handle
        targetSdk = 34
        versionCode = 22
        versionName = appVersion
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/plexrefresh.jks")
            storePassword = providers.gradleProperty("PLEXREFRESH_STORE_PASSWORD").getOrElse("")
            keyAlias = "plexrefresh"
            keyPassword = providers.gradleProperty("PLEXREFRESH_KEY_PASSWORD").getOrElse("")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // without the private keystore (e.g. a fresh clone) sign with the debug key, so the build still works
            signingConfig = signingConfigs.getByName(
                if (rootProject.file("keystore/plexrefresh.jks").exists()) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "PlexRefresh-$appVersion.apk"
        }
    }
}
