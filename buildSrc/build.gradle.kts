plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
}

dependencies {
    testImplementation(gradleTestKit())
    testImplementation("junit:junit:4.13.2")
}

gradlePlugin {
    plugins {
        create("architectureBoundaries") {
            id = "com.geekplay.architecture-boundaries"
            implementationClass = "com.geekplay.buildlogic.ArchitectureBoundaryPlugin"
        }
    }
}
