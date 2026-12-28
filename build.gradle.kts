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

        // Enforce >= 90% line coverage on pure-JVM modules (:protocol, :imaging, :core)
        if (project.name in setOf("protocol", "imaging", "core")) {
            tasks.register<JacocoCoverageVerification>("jacocoVerify") {
                group = "verification"
                description = "Verifies minimum line coverage for pure-JVM module :${project.name}"
                dependsOn("jacocoReport")
                executionData.setFrom(execFiles)
                classDirectories.setFrom(classDirs)
                sourceDirectories.setFrom(sourceDirs)
                violationRules {
                    rule {
                        limit {
                            counter = "LINE"
                            value = "COVEREDRATIO"
                            minimum = "0.90".toBigDecimal()
                        }
                    }
                }
            }
        }
    }
}

tasks.register("jacocoCoverageReport") {
    group = "verification"
    description = "Generates JaCoCo coverage reports for all modules and verifies pure-JVM thresholds"
    dependsOn(
        ":protocol:jacocoVerify",
        ":imaging:jacocoVerify",
        ":core:jacocoVerify",
        ":ble:jacocoReport",
        ":app:jacocoReport",
    )
}
