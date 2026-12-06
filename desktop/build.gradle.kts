plugins {
    `java-library`
}

val gdxVersion = "1.14.2"

dependencies {
    api(project(":usecases"))
    testImplementation(project(":persistence"))
    implementation(platform("org.lwjgl:lwjgl-bom:3.4.3"))
    implementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:$gdxVersion")
    implementation("com.badlogicgames.gdx:gdx-freetype:$gdxVersion")
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-desktop")
    runtimeOnly("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-desktop")
}
