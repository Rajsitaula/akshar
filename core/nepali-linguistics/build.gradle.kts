/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlinx.kover)
}

val webTarget = providers.gradleProperty("akshar.web").orNull == "true"

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
        val mainCompilation = compilations.getByName("main")
        compilations.create("rustBench") {
            associateWith(mainCompilation)
            defaultSourceSet {
                kotlin.srcDir(rootProject.file("benchmarks/rust-core/jvm-runner/src"))
                dependencies {
                    implementation(libs.kotlinx.serialization.json)
                }
            }
        }
    }

    // iOS: NepaliLinguisticsKit static framework for every Apple target, bundled into one XCFramework
    // (./gradlew :core:nepali-linguistics:assembleNepaliLinguisticsKitXCFramework).
    val xcf = XCFramework("NepaliLinguisticsKit")
    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "NepaliLinguisticsKit"
            isStatic = true
            xcf.add(this)
        }
    }

    // The website's engine, only with -Pakshar.web=true: Android, iOS and F-Droid builds never
    // configure a JavaScript target or look for Node. Built by scripts/web/build-core-js.sh.
    if (webTarget) {
        js {
            nodejs()
            useEsModules()
            generateTypeScriptDefinitions()
            binaries.library()
            compilerOptions {
                target.set("es2015")
                freeCompilerArgs.add("-Xes-long-as-bigint")
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            implementation(libs.kotest.assertions.core)
            implementation(libs.kotest.property)
            implementation(libs.kotest.runner.junit5)
            implementation(libs.kotlin.test.junit5)
        }
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.register<JavaExec>("runBenchmark") {
    group = "verification"
    description = "Run Akshar Engine JVM benchmark CLI against benchmarks/datasets"
    val jvmMain = kotlin.jvm().compilations.getByName("main")
    dependsOn(jvmMain.compileTaskProvider)
    classpath(jvmMain.output.allOutputs, jvmMain.runtimeDependencyFiles)
    mainClass.set("org.akshar.linguistics.benchmark.AksharBenchmarkCli")
    workingDir = rootProject.projectDir
}

// The reference answers that hold every other build of the engine to the JVM's behaviour.
// GoldenVectorsTest fails when they are out of date.
tasks.register<JavaExec>("writeGoldenVectors") {
    group = "verification"
    description = "Write core/nepali-linguistics/testvectors/v1 from the JVM engine"
    val jvmTest = kotlin.jvm().compilations.getByName("test")
    dependsOn(jvmTest.compileTaskProvider)
    classpath(jvmTest.output.allOutputs, jvmTest.runtimeDependencyFiles)
    mainClass.set("org.akshar.linguistics.vectors.GoldenVectorsKt")
    workingDir = rootProject.projectDir
}

tasks.register("prepareRustBench") {
    group = "verification"
    description = "Compile benchmarks/rust-core JVM runner outside commonMain and write its classpath"
    val rustBench = kotlin.jvm().compilations.getByName("rustBench")
    dependsOn(rustBench.compileTaskProvider)
    val cpFile = layout.buildDirectory.file("rust-bench/classpath.txt")
    outputs.file(cpFile)
    doLast {
        val cp = (rustBench.output.allOutputs.files + rustBench.runtimeDependencyFiles.files)
            .joinToString(File.pathSeparator) { it.absolutePath }
        cpFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(cp)
        }
    }
}

if (webTarget) {
    // ENGINE_VERSION of the web facade. The build script passes the hash of the engine sources.
    val engineVersion = providers.gradleProperty("projectVersionName").get() +
        "+core." + providers.gradleProperty("akshar.web.coreHash").getOrElse("dev")
    val generateWebVersion = tasks.register("generateWebVersion") {
        val outputDir = layout.buildDirectory.dir("generated/webVersion/kotlin")
        inputs.property("engineVersion", engineVersion)
        outputs.dir(outputDir)
        doLast {
            outputDir.get().file("EngineVersion.kt").asFile.writeText(
                "package org.akshar.linguistics.web\n\ninternal const val ENGINE_VERSION: String = \"$engineVersion\"\n",
            )
        }
    }
    kotlin.sourceSets.named("jsMain") { kotlin.srcDir(generateWebVersion) }

    // The Node.js on the PATH, not a second one downloaded by Gradle.
    extensions.configure<org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec> {
        download.set(false)
    }
}
