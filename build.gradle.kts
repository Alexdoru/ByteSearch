plugins {
    java
    application
    alias(libs.plugins.shadow)
}

group = "bytesearch"
version = providers.gradleProperty("version")
    .orElse(
        providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
            isIgnoreExitValue = true
        }.standardOutput.asText.map { it.trim() }.filter { it.isNotEmpty() }
    )
    .getOrElse("dev")

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation(libs.asm)
    implementation(libs.asm.tree)
    implementation(libs.asm.analysis)
    implementation(libs.picocli)
    implementation(libs.gson)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass = "bytesearch.cli.Main"
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Werror"))
}

tasks.compileJava {
    options.release = 17
}

val generateVersionResource by tasks.registering {
    val outputDir = layout.buildDirectory.dir("generated/version-resource")
    val toolVersion = project.version.toString()
    inputs.property("version", toolVersion)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("bytesearch/version.properties").asFile
        file.parentFile.mkdirs()
        file.writeText("version=$toolVersion\n")
    }
}

sourceSets.main {
    resources.srcDir(generateVersionResource)
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "1g"
}

tasks.shadowJar {
    archiveBaseName = "bytesearch"
    archiveClassifier = "all"
    mergeServiceFiles()
}
