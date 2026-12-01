import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("org.json:json:20250517")
}

kotlin.sourceSets.main {
    kotlin.srcDir(rootProject.file("../dotplayer/app/src/main/java/com/dotplayer/catalog"))
}

compose.desktop {
    application {
        mainClass = "com.dotplayer.demo.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "dotplayer"
            packageVersion = "1.3.0"
            modules("java.desktop", "java.logging", "jdk.unsupported", "jdk.crypto.ec")
            appResourcesRootDir.set(project.layout.projectDirectory.dir("app-resources"))
            windows {
                iconFile.set(project.file("dotplayer.ico"))
                menu = true
                menuGroup = "dotplayer"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "3e084f66-7bd6-4d46-8a78-19ad3a4e90aa"
            }
        }
    }
}
