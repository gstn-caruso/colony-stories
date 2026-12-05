plugins {
    application
}

dependencies {
    implementation(project(":application"))
}

application {
    mainClass.set("com.colonystories.headless.MainKt")
}

tasks.run {
    workingDir(rootProject.projectDir)
}
