import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":catalog"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.jna)
    implementation(libs.json)
    testImplementation(libs.junit)
}

tasks.jar {
    manifest.attributes("Implementation-Version" to project.version.toString())
}

val bundleVlc = providers.gradleProperty("dotplayer.bundleVlc").map(String::toBooleanStrict).orElse(true)

compose.desktop {
    application {
        mainClass = "com.dotplayer.demo.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "dotplayer"
            packageVersion = project.version.toString()
            modules("java.desktop", "java.logging", "jdk.unsupported", "jdk.crypto.ec")
            if (bundleVlc.get()) appResourcesRootDir.set(project.layout.projectDirectory.dir("app-resources"))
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
