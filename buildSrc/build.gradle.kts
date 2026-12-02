plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("org.ow2.asm:asm-tree:9.7")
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
