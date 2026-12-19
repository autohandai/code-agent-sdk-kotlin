import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.10"
    kotlin("plugin.serialization") version "2.4.10"
    `java-library`
    `maven-publish`
    signing
}

group = "ai.autohand"
version = "1.0.0-SNAPSHOT"

repositories {
    mavenCentral()
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
    withSourcesJar()
    withJavadocJar()
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

val examplesSourceSet = sourceSets.create("examples") {
    kotlin.srcDir("examples")
    compileClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get()
    runtimeClasspath += output + compileClasspath
}

tasks.named("check") {
    dependsOn(examplesSourceSet.classesTaskName)
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
    }
}

publishing {
    publications {
        create<MavenPublication>("mavenKotlin") {
            from(components["java"])
            artifactId = "code-agent-sdk-kotlin"
            pom {
                name.set("Autohand Code Agent SDK for Kotlin")
                description.set("Autohand Code Agent SDK for Kotlin: coroutine-native CLI-backed agent orchestration with Flow streaming, sealed events, docs at https://autohand.ai/docs/agent-sdk/, and examples.")
                url.set("https://autohand.ai/docs/agent-sdk/")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                organization {
                    name.set("Autohand AI")
                    url.set("https://autohand.ai")
                }
                developers {
                    developer {
                        id.set("autohandai")
                        name.set("Autohand AI")
                        email.set("hey@autohand.ai")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/autohandai/code-agent-sdk-kotlin.git")
                    developerConnection.set("scm:git:ssh://git@github.com/autohandai/code-agent-sdk-kotlin.git")
                    url.set("https://github.com/autohandai/code-agent-sdk-kotlin")
                }
            }
        }
    }
}

signing {
    val signingKey = System.getenv("GPG_SIGNING_KEY")
    val signingPassword = System.getenv("GPG_SIGNING_PASSWORD")
    isRequired = !signingKey.isNullOrBlank()
    if (!signingKey.isNullOrBlank()) {
        useInMemoryPgpKeys(signingKey, signingPassword ?: "")
        sign(publishing.publications["mavenKotlin"])
    }
}
