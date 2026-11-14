import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    `java-gradle-plugin`
    `maven-publish`
}

group = "xyz.louis.kstrings"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

gradlePlugin {
    plugins {
        create("kstrings") {
            id = "kstrings"
            implementationClass = "xyz.louis.kstrings.gradle.KstringsPlugin"
            displayName = "kstrings"
            description = "Generates type-safe Kotlin accessors from YAML string files."
        }
    }
}

dependencies {
    implementation(libs.snakeyaml.engine)
    implementation(libs.kotlinpoet)
    compileOnly(libs.kotlin.gradlePlugin)

    testImplementation(libs.kotlin.testJunit)
    testImplementation(libs.junit)
}
