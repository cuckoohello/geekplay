package com.geekplay.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

/** Configuration-cache-safe report generated from project dependencies during configuration. */
abstract class VerifyArchitectureBoundariesTask : DefaultTask() {
    @get:Input
    abstract val violations: org.gradle.api.provider.ListProperty<String>

    @TaskAction
    fun verify() {
        val failures = violations.get()
        if (failures.isNotEmpty()) {
            throw GradleException(
                failures.joinToString(
                    prefix = "Architecture boundary violations:\n",
                    separator = "\n",
                ),
            )
        }
    }
}

class ArchitectureBoundaryPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val task = project.tasks.register(
            "verifyArchitectureBoundaries",
            VerifyArchitectureBoundariesTask::class.java,
        ) {
            group = "verification"
            description = "Verifies forbidden cross-module project dependencies."
        }
        project.gradle.projectsEvaluated {
            val dependencies = project.rootProject.subprojects.associate { module ->
                module.path to module.configurations
                    .flatMap { configuration ->
                        configuration.dependencies.mapNotNull { dependency ->
                            (dependency as? org.gradle.api.artifacts.ProjectDependency)?.path
                        }
                    }
                    .toSet()
            }
            task.configure {
                violations.set(findViolations(dependencies))
            }
        }
    }
}

internal fun findViolations(dependencies: Map<String, Set<String>>): List<String> = buildList {
    fun forbid(module: String, forbidden: Set<String>) {
        val actual = dependencies[module].orEmpty().intersect(forbidden)
        if (actual.isNotEmpty()) add("$module must not depend on ${actual.sorted()}")
    }
    val protocolImplementations = setOf(
        ":protocol-carplay",
        ":protocol-carlife",
        ":protocol-carplay-ui",
    )
    forbid(":projection-model", dependencies.keys - setOf(":projection-model"))
    forbid(
        ":product-settings",
        protocolImplementations +
            setOf(
                ":app",
                ":host-ui-model",
                ":ui-host",
                ":ui-geekplay",
                ":ui-xcertplay",
                ":platform-android",
                ":platform-gkui",
                ":platform-byd",
            ),
    )
    forbid(":projection-runtime", protocolImplementations + setOf(":app", ":ui-host"))
    forbid(
        ":host-ui-model",
        protocolImplementations +
            setOf(
                ":app",
                ":ui-host",
                ":ui-geekplay",
                ":ui-xcertplay",
                ":platform-android",
                ":platform-gkui",
                ":platform-byd",
            ),
    )
    forbid(
        ":projection-application",
        protocolImplementations +
            setOf(
                ":app",
                ":ui-host",
                ":platform-android",
                ":platform-gkui",
                ":platform-byd",
            ),
    )
    forbid(":projection-recovery", protocolImplementations + setOf(":platform-android", ":app"))
    forbid(":vehicle-domain", dependencies.keys - setOf(":vehicle-domain"))
    forbid(
        ":platform-android",
        protocolImplementations + setOf(":app", ":ui-host", ":core"),
    )
    forbid(":platform-gkui", protocolImplementations + setOf(":app"))
    forbid(":platform-byd", protocolImplementations + setOf(":app"))
    forbid(
        ":projection-presentation-android",
        protocolImplementations +
            setOf(
                ":app",
                ":ui-host",
                ":platform-gkui",
                ":platform-byd",
                ":core",
            ),
    )
    forbid(":ui-host", protocolImplementations + setOf(":app", ":platform-gkui", ":platform-byd"))
    forbid(
        ":ui-geekplay",
        protocolImplementations +
            setOf(
                ":app",
                ":product-settings",
                ":platform-gkui",
                ":platform-byd",
                ":ui-xcertplay",
            ),
    )
    forbid(
        ":ui-xcertplay",
        protocolImplementations +
            setOf(
                ":app",
                ":product-settings",
                ":platform-gkui",
                ":platform-byd",
                ":ui-geekplay",
            ),
    )
    forbid(
        ":protocol-carplay",
        setOf(
            ":app",
            ":ui-host",
            ":platform-gkui",
            ":platform-byd",
            ":protocol-carlife",
        ),
    )
    forbid(
        ":protocol-carlife",
        setOf(
            ":app",
            ":ui-host",
            ":platform-gkui",
            ":platform-byd",
            ":protocol-carplay",
            ":core",
        ),
    )
}
