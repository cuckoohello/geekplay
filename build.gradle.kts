// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    id("com.geekplay.architecture-boundaries")
}

subprojects {
    tasks.withType<Test>().configureEach {
        // Robolectric resolves instrumented SDKs outside Gradle's repositories.
        systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    }
}
