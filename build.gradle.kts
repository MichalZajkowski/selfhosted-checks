plugins {
    kotlin("jvm") version "2.1.0"
    kotlin("plugin.serialization") version "2.1.0"
    application
    id("com.gradleup.shadow") version "8.3.5"
}

group = "io.github.michalzajkowski"
version = "0.2.3"

repositories {
    mavenCentral()
}

val ktorVersion = "3.0.2"

dependencies {
    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-java:$ktorVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.16")

    testImplementation(kotlin("test-junit5"))
    testImplementation("io.ktor:ktor-client-mock:$ktorVersion")
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass.set("selfhostedchecks.MainKt")
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
    doNotTrackState("Prevents Windows+IntelliJ file locking on test result cleanup")
    binaryResultsDirectory.set(
        file(System.getProperty("java.io.tmpdir")).resolve("gradle-test-binary/${project.name}")
    )
}

tasks.shadowJar {
    archiveBaseName.set("selfhosted-checks")
    archiveClassifier.set("")
    archiveVersion.set("")
    mergeServiceFiles()
}
