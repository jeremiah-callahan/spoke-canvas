import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.compiler) apply false
}

val jacocoLineFloors = mapOf(
    "protocol" to "0.90",
    "imaging" to "0.90",
    "core" to "0.90",
    "app" to "0.85",
    "ble" to "0.40",
)

val jacocoExcludes = listOf(
    "**/R.class",
    "**/R$*.class",
    "**/BuildConfig.*",
    "**/Manifest*.*",
    "**/*Test*.*",
    "**/ComposableSingletons$*.class",
)

subprojects {
    apply(plugin = "jacoco")

    extensions.configure<JacocoPluginExtension> {
        toolVersion = "0.8.13"
    }

    tasks.withType<Test>().configureEach {
        extensions.configure<JacocoTaskExtension> {
            isIncludeNoLocationClasses = true
            excludes = listOf("jdk.internal.*")
        }
    }

    afterEvaluate {
        val testTaskName = if (tasks.findByName("testDebugUnitTest") != null) "testDebugUnitTest" else "test"
        val classDirs = files(
            fileTree(layout.buildDirectory.dir("classes/kotlin/main")) { exclude(jacocoExcludes) },
            fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) { exclude(jacocoExcludes) },
            fileTree(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) {
                exclude(jacocoExcludes)
            },
        )
        val execFiles = fileTree(layout.buildDirectory) {
            include("jacoco/*.exec", "outputs/unit_test_code_coverage/**/*.exec")
        }
        val sourceDirs = files("src/main/kotlin", "src/main/java")

        tasks.register<JacocoReport>("jacocoReport") {
            group = "verification"
            description = "Generates XML & HTML JaCoCo coverage report for :${project.name}"
            dependsOn(testTaskName)
            reports {
                xml.required.set(true)
                html.required.set(true)
                csv.required.set(false)
            }
            executionData.setFrom(execFiles)
            classDirectories.setFrom(classDirs)
            sourceDirectories.setFrom(sourceDirs)
        }

        // Enforce minimum JaCoCo line-coverage floor across every module
        val minimumLineRatio = jacocoLineFloors[project.name]
        if (minimumLineRatio != null) {
            tasks.register<JacocoCoverageVerification>("jacocoVerify") {
                group = "verification"
                description = "Verifies minimum line coverage ($minimumLineRatio) for :${project.name}"
                dependsOn("jacocoReport")
                executionData.setFrom(execFiles)
                classDirectories.setFrom(classDirs)
                sourceDirectories.setFrom(sourceDirs)
                violationRules {
                    rule {
                        limit {
                            counter = "LINE"
                            value = "COVEREDRATIO"
                            minimum = minimumLineRatio.toBigDecimal()
                        }
                    }
                }
            }
        }
    }
}

tasks.register("jacocoCoverageReport") {
    group = "verification"
    description = "Generates JaCoCo coverage reports and verifies line-coverage floors for all modules"
    dependsOn(
        ":protocol:jacocoVerify",
        ":imaging:jacocoVerify",
        ":core:jacocoVerify",
        ":ble:jacocoVerify",
        ":app:jacocoVerify",
    )
}
