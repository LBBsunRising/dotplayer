plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    android {
        namespace = "com.dotplayer.demo.shared"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 24
        androidResources.enable = true
    }
    jvm()

    sourceSets.commonMain.dependencies {
        api(compose.runtime)
        api(compose.foundation)
        api(compose.material3)
        api(compose.components.resources)
        api(libs.coroutines.core)
        implementation(libs.serialization.json)
    }
    sourceSets.jvmTest.dependencies { implementation(libs.junit) }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.dotplayer.demo.resources"
}
