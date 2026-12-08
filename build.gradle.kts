import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    base
    kotlin("jvm") version "2.5.0" apply false
}

val baselineVersion = providers.fileContents(layout.projectDirectory.file("VERSION")).asText.get().trim()
val stableVersion = Regex("v(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)")
val appVersion = if (layout.projectDirectory.file(".git").asFile.exists()) {
    val versionTag = providers.exec {
        commandLine(
            "git", "describe", "--tags", "--first-parent", "--long", "--match", "v[0-9]*.[0-9]*.[0-9]*",
            "--exclude", "*-*", "--exclude", "*+*",
        )
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    val tag = versionTag.substringBefore('-')
    when {
        !stableVersion.matches(tag) -> "$baselineVersion-SNAPSHOT"
        versionTag.startsWith("$tag-0-") -> tag.removePrefix("v")
        else -> "${tag.removePrefix("v")}-SNAPSHOT"
    }
} else {
    "$baselineVersion-SNAPSHOT"
}

allprojects {
    group = "com.colonystories"
    version = appVersion
}

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")

    repositories {
        mavenCentral()
    }

    configure<KotlinJvmProjectExtension> {
        jvmToolchain(25)
        compilerOptions {
            allWarningsAsErrors.set(true)
        }
    }

    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:6.1.3"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }
}

tasks.check {
    dependsOn(subprojects.map { "${it.path}:check" })
}

tasks.assemble {
    dependsOn(subprojects.map { "${it.path}:assemble" })
}
