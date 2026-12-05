plugins {
    `java-library`
}

dependencies {
    api(project(":simulation"))
    implementation("com.h2database:h2:2.5.252")
}
