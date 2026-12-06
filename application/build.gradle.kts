plugins {
    application
}

val headlessLauncher = sourceSets.create("headlessLauncher")
val windowsSmoke = sourceSets.create("windowsSmoke") {
    compileClasspath = sourceSets.main.get().runtimeClasspath
}

tasks.register<Jar>("windowsSmokeAgent") {
    archiveFileName.set("windows-smoke-agent.jar")
    from(windowsSmoke.output)
    manifest.attributes("Premain-Class" to "com.colonystories.application.acceptance.WindowsSmokeAgent")
}

dependencies {
    implementation(project(":usecases"))
    implementation(project(":persistence"))
    implementation(project(":desktop"))
    add(headlessLauncher.implementationConfigurationName, project(":headless"))
    add(headlessLauncher.implementationConfigurationName, project(":persistence"))
}

application {
    applicationName = "desktop"
    mainClass.set("com.colonystories.application.desktop.DesktopMainKt")
    applicationDefaultJvmArgs =
        listOf("--enable-native-access=ALL-UNNAMED", "-Dorg.lwjgl.system.memoryBackend=ffm")
}

tasks.run {
    workingDir(rootProject.projectDir)
}

val desktopClasspath = sourceSets.main.get().runtimeClasspath
val launchJdk = javaToolchains.launcherFor(java.toolchain)
val launchWorkingDir = rootProject.projectDir
val headlessMainClass = "com.colonystories.application.headless.HeadlessMainKt"

val headlessLauncherJar = tasks.register<Jar>("headlessLauncherJar") {
    archiveClassifier.set("headless")
    from(headlessLauncher.output)
}

val headlessClasspath = files(
    headlessLauncherJar,
    configurations.named(headlessLauncher.runtimeClasspathConfigurationName),
)

val headlessStartScripts = tasks.register<CreateStartScripts>("headlessStartScripts") {
    applicationName = "headless"
    mainClass.set(headlessMainClass)
    classpath = headlessClasspath
    outputDir = layout.buildDirectory.dir("headlessScripts").get().asFile
}

distributions {
    create("headless") {
        distributionBaseName.set("headless")
        contents {
            into("bin") {
                from(headlessStartScripts)
                filePermissions { unix("rwxr-xr-x") }
            }
            into("lib") { from(headlessClasspath) }
        }
    }
}

fun JavaExec.configureHeadless() {
    mainClass.set(headlessMainClass)
    classpath = headlessClasspath
    javaLauncher.set(launchJdk)
    workingDir(launchWorkingDir)
}

tasks.register<JavaExec>("runHeadless") {
    group = "application"
    description = "Runs the headless diagnostics."
    configureHeadless()
}

// Keep the existing Gradle entry points while assembling both launchers here.
project(":headless").tasks.register<JavaExec>("run") {
    group = "application"
    configureHeadless()
}

project(":desktop").tasks.register<JavaExec>("run") {
    group = "application"
    mainClass.set(application.mainClass)
    jvmArgs(application.applicationDefaultJvmArgs)
    classpath = desktopClasspath
    javaLauncher.set(launchJdk)
    workingDir(launchWorkingDir)
}

fun Project.installAlias(distribution: TaskProvider<Sync>) {
    val destination = layout.buildDirectory.dir("install/$name")
    tasks.register<Sync>("installDist") {
        group = "distribution"
        dependsOn(distribution)
        from(distribution.map { it.destinationDir })
        into(destination)
    }
}

project(":desktop").installAlias(tasks.installDist)
project(":headless").installAlias(tasks.named<Sync>("installHeadlessDist"))
