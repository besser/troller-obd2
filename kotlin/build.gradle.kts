import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Lib Kotlin/JVM pura (sem Android) do protocolo da SID901.
// Distribuída pelo JitPack a partir das tags kotlin-vX.Y.Z: com.github.besser:troller-obd2:kotlin-vX.Y.Z
plugins {
    kotlin("jvm") version "2.2.10"
    `java-library`
    `maven-publish`
}

// O JitPack informa GROUP, ARTIFACT e VERSION no ambiente do build.
group = System.getenv("GROUP") ?: "com.github.besser"
version = System.getenv("VERSION") ?: "dev"

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    val vectors = rootDir.resolve("../vectors")
    inputs.dir(vectors)
    systemProperty("vectors.dir", vectors.absolutePath)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = System.getenv("ARTIFACT") ?: "troller-obd2"
            from(components["java"])
        }
    }
}
