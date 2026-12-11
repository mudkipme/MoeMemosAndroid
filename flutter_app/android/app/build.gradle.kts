plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

android {
    namespace = "me.mudkip.moe_memos"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "me.mudkip.moe_memos"
        // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = flutter.minSdkVersion
        targetSdk = flutter.targetSdkVersion
        // Uses the version code from pubspec.yaml. When using split APKs, 1000 * ABI_VERSION
        // is added automatically by Flutter. (https://developer.android.com/studio/build/configure-apk-splits#configure-APK-versions)
        // You can force using the value of versionCode by specifying the `-P force-version-code-ignoring-abi=true`
        // flag during build.
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    val signingVariables = listOf(
        "ANDROID_SIGNING_STORE_FILE", "ANDROID_SIGNING_STORE_PASSWORD",
        "ANDROID_SIGNING_KEY_ALIAS", "ANDROID_SIGNING_KEY_PASSWORD",
    ).associateWith { System.getenv(it) }
    val hasReleaseSigning = signingVariables.values.any { !it.isNullOrBlank() }
    if (hasReleaseSigning) {
        require(signingVariables.values.all { !it.isNullOrBlank() }) {
            "All four ANDROID_SIGNING_* variables are required for release signing."
        }
        signingConfigs.create("distribution") {
            storeFile = file(signingVariables.getValue("ANDROID_SIGNING_STORE_FILE")!!)
            storePassword = signingVariables.getValue("ANDROID_SIGNING_STORE_PASSWORD")
            keyAlias = signingVariables.getValue("ANDROID_SIGNING_KEY_ALIAS")
            keyPassword = signingVariables.getValue("ANDROID_SIGNING_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "distribution" else "debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
