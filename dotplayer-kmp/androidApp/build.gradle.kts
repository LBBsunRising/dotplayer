plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val androidBase = rootProject.file("../dotplayer/app")
val releaseSigning = listOf(
    "DOTPLAYER_ANDROID_KEYSTORE", "DOTPLAYER_ANDROID_STORE_PASSWORD",
    "DOTPLAYER_ANDROID_KEY_ALIAS", "DOTPLAYER_ANDROID_KEY_PASSWORD",
).map { providers.environmentVariable(it).orNull }
val useTestKey = providers.gradleProperty("dotplayer.testSigning").map(String::toBooleanStrict).orElse(false)
val useReleaseKey = !useTestKey.get() && releaseSigning.any { !it.isNullOrBlank() }
require(!useReleaseKey || releaseSigning.all { !it.isNullOrBlank() }) {
    "Provide all four DOTPLAYER_ANDROID_* signing variables."
}

android {
    namespace = "com.dotplayer.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "com.dotplayer.app"
        minSdk = 24
        targetSdk = 36
        versionCode = providers.gradleProperty("dotplayer.versionCode").get().toInt()
        versionName = project.version.toString()
        buildConfigField("String", "LIBVLC_VERSION", "\"${libs.versions.android.vlc.get()}\"")
        manifestPlaceholders["dotplayerApplication"] = "com.dotplayer.app.CrossPlatformApplication"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.getByName("main") {
        manifest.srcFile(androidBase.resolve("src/main/AndroidManifest.xml"))
        kotlin.directories.add(androidBase.resolve("src/main/java").path)
        res.directories.add(androidBase.resolve("src/main/res").path)
        assets.directories.add(androidBase.resolve("src/main/assets").path)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "x86_64")
        isUniversalApk = false
    }
    packaging.jniLibs.excludes += setOf("**/armeabi-v7a/**", "**/x86/**")
    if (useReleaseKey) signingConfigs.create("distribution") {
        storeFile = file(requireNotNull(releaseSigning[0]))
        storePassword = releaseSigning[1]
        keyAlias = releaseSigning[2]
        keyPassword = releaseSigning[3]
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        signingConfig = when {
            useReleaseKey -> signingConfigs.getByName("distribution")
            useTestKey.get() -> signingConfigs.getByName("debug")
            else -> null
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), androidBase.resolve("proguard-rules.pro"))
    }
}

ksp {
    arg("room.schemaLocation", androidBase.resolve("schemas").path)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":catalog"))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.animation)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.datastore.preferences)
    implementation(libs.room.runtime)
    implementation(libs.android.media)
    ksp(libs.room.compiler)
    implementation(libs.android.vlc)
}
