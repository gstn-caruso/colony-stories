plugins {
    application
}

val gdxVersion = "1.14.2"

dependencies {
    implementation(project(":application"))
    implementation(project(":simulation"))
    implementation(project(":persistence"))
    implementation(platform("org.lwjgl:lwjgl-bom:3.4.3"))
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:$gdxVersion")
    implementation("com.badlogicgames.gdx:gdx-freetype:$gdxVersion")
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-desktop")
    runtimeOnly("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-desktop")
}

application {
    mainClass.set("com.colonystories.desktop.MainKt")
    applicationDefaultJvmArgs =
        listOf("--enable-native-access=ALL-UNNAMED", "-Dorg.lwjgl.system.memoryBackend=ffm")
}

tasks.run {
    workingDir(rootProject.projectDir)
}
