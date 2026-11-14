import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeCompiler)
    `maven-publish`
}

group = "xyz.louis.strings"
version = "2.0.0"

kotlin {
    android {
        namespace = "xyz.louis.strings"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        withHostTest {}
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Strings"
            isStatic = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.compose.ui)
        }
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.ui.text)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
