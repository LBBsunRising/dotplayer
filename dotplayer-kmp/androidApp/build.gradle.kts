plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val androidBase = rootProject.file("../dotplayer/app")

android {
    namespace = "com.dotplayer.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "com.dotplayer.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 10
        versionName = "1.4.0"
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
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), androidBase.resolve("proguard-rules.pro"))
    }
}

ksp {
    arg("room.schemaLocation", androidBase.resolve("schemas").path)
}

dependencies {
    implementation(project(":shared"))
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.media:media:1.7.1")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("org.videolan.android:libvlc-all:3.7.8")
}
