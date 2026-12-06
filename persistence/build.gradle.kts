plugins {
    `java-library`
}

dependencies {
    api(project(":usecases"))
    implementation("com.h2database:h2:2.5.252")
}
