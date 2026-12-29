/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    alias(libs.plugins.agp.application)
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.mikepenz.aboutlibraries)
    alias(libs.plugins.kotest)
    alias(libs.plugins.kotlinx.kover)
}

val projectApplicationId: String by project
val projectMinSdk: String by project
val projectTargetSdk: String by project
val projectCompileSdk: String by project
val compileSdkMinorLevel: String by project
val projectVersionCode: String by project
val projectVersionName: String by project
val projectVersionNameSuffix = projectVersionName.substringAfter("-", "").let { suffix ->
    if (suffix.isNotEmpty()) {
        "-$suffix"
    } else {
        suffix
    }
}

// Neural transliteration is part of every build of every edition (owner decision of 2026-12-25,
// v0.9.0-alpha.1): the recorded TransliterationLM model files (src/neuralModel/assets) are packaged,
// ONNX Runtime is linked into the Strict Offline Edition as well, and the user setting is on by
// default. It adds no permission. A build without the model does not exist: there is no build
// property for it, so that no untested second build can drift from the one CI checks.
// Decision record: docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md
val neuralModelAssetRoot = "src/neuralModel/assets"
val neuralModelAssetDir = "ime/translit/tlm-v8-compact"
val neuralModelFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "vocab.json", "config.json", "LICENSE")
// Reference answers of the parity self-test in the developer tools: debug builds only (group
// transliteration-parity-selftest of docs/ASSET_PROVENANCE.json). Never in a release.
val neuralSelfTestAssetRoot = "src/neuralSelfTest/assets"

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs.set(listOf(
            "-opt-in=kotlin.contracts.ExperimentalContracts",
            "-jvm-default=enable",
            "-Xwhen-guards",
            "-Xexplicit-backing-fields",
            "-Xcontext-parameters",
            "-XXLanguage:+LocalTypeAliases",
        ))
    }
}

configure<ApplicationExtension> {
    namespace = "dev.patrickgold.florisboard"
    compileSdk = projectCompileSdk.toInt()
    compileSdkMinor = compileSdkMinorLevel.toInt()
    buildToolsVersion = tools.versions.buildTools.get()
    ndkVersion = tools.versions.ndk.get()

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    defaultConfig {
        applicationId = projectApplicationId
        minSdk = projectMinSdk.toInt()
        targetSdk = projectTargetSdk.toInt()
        versionCode = projectVersionCode.toInt()
        versionName = projectVersionName.substringBefore("-")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "BUILD_COMMIT_HASH", "\"${getGitCommitHash().get()}\"")
        buildConfigField("String", "FLADDONS_API_VERSION", "\"v~draft2\"")
        buildConfigField("String", "FLADDONS_STORE_URL", "\"beta.addons.florisboard.org\"")
        // The build carries the transliteration model and its runtime: the "neural transliteration"
        // setting is on by default. True in every build since v0.9.0-alpha.1.
        buildConfigField("boolean", "HAS_NEURAL_TRANSLITERATION", "true")

        sourceSets {
            maybeCreate("main").apply {
                assets.directories += "src/main/assets"
                val localNepaliAkdPath = providers.gradleProperty("akshar.localNepaliAkd").orNull
                if (!localNepaliAkdPath.isNullOrBlank()) {
                    val srcFile = file(localNepaliAkdPath)
                    require(srcFile.isFile) {
                        "akshar.localNepaliAkd file does not exist: ${srcFile.absolutePath}"
                    }
                    val overlayDir = layout.buildDirectory.dir("generated/aksharLocalDict").get().asFile
                    val targetFile = File(overlayDir, "ime/dict/ne_NP/akshar_ne_local.akd")
                    targetFile.parentFile.mkdirs()
                    srcFile.copyTo(targetFile, overwrite = true)
                    assets.directories += overlayDir.path
                }
                val missing = neuralModelFiles.filter {
                    !file("$neuralModelAssetRoot/$neuralModelAssetDir/$it").isFile
                }
                require(missing.isEmpty()) {
                    "The build needs the recorded transliteration model files in " +
                        "app/$neuralModelAssetRoot/$neuralModelAssetDir; missing: $missing. " +
                        "See tools/provenance/README.md (translit_model.py --fetch)."
                }
                assets.directories += neuralModelAssetRoot
            }
        }
    }

    androidResources {
        // The bundled Shrota voice model (Offline Complete and Full Editions) is memory-mapped straight
        // from the APK. The transliteration model (every edition) is stored uncompressed as well.
        noCompress += "onnx"
        // Language model packs (`ime/lm/<locale>/<pack>/*.aklm`) are mapped in place as well.
        noCompress += "aklm"
    }

    bundle {
        language {
            // We disable language split because Akshar does not use
            // runtime Google Play Service APIs and thus cannot dynamically
            // request to download the language resources for a specific locale.
            enableSplit = false
        }
    }

    dependenciesInfo {
        // Omit Google Play's proprietary encrypted DEPENDENCY_INFO_BLOCK signing block
        // so release APKs pass F-Droid / IzzyOnDroid scanner and reproducibility checks.
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    flavorDimensions += "edition"
    productFlavors {
        // Strict Offline: no INTERNET, no RECORD_AUDIO, no voice typing code path at all.
        create("offline") {
            dimension = "edition"
            buildConfigField("boolean", "IS_OFFLINE_EDITION", "true")
            buildConfigField("boolean", "HAS_ONDEVICE_VOICE", "false")
            buildConfigField("boolean", "HAS_ONDEVICE_ENGLISH_VOICE", "false")
            buildConfigField("boolean", "HAS_SYSTEM_VOICE", "false")
        }
        // Offline Complete (Google Play & GitHub): Strict Offline plus RECORD_AUDIO, on-device
        // Shrota Nepali voice typing, and Android on-device English voice typing. Still zero
        // INTERNET and never falls back to cloud speech recognition.
        create("voice") {
            dimension = "edition"
            buildConfigField("boolean", "IS_OFFLINE_EDITION", "true")
            buildConfigField("boolean", "HAS_ONDEVICE_VOICE", "true")
            buildConfigField("boolean", "HAS_ONDEVICE_ENGLISH_VOICE", "true")
            buildConfigField("boolean", "HAS_SYSTEM_VOICE", "false")
        }
        // Full (GitHub): both on-device voice engines plus optional system speech recognition
        // fallback requiring explicit user consent.
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "IS_OFFLINE_EDITION", "false")
            buildConfigField("boolean", "HAS_ONDEVICE_VOICE", "true")
            buildConfigField("boolean", "HAS_ONDEVICE_ENGLISH_VOICE", "true")
            buildConfigField("boolean", "HAS_SYSTEM_VOICE", "true")
        }
    }

    // The Shrota runtime glue (AudioRecord, the recogniser on ONNX Runtime) and the bundled voice
    // model are shared by the two editions that have on-device voice typing. The Strict Offline
    // Edition never sees them: its ONNX Runtime runs the transliteration model and nothing else.
    sourceSets {
        listOf("voice", "full").forEach { edition ->
            maybeCreate(edition).apply {
                kotlin.directories += "src/shrota/kotlin"
                assets.directories += "src/shrota/assets"
            }
        }
        // Debug builds carry the reference answers of the parity self-test.
        maybeCreate("debug").apply {
            assets.directories += neuralSelfTestAssetRoot
        }
    }

    val releaseKeystorePath = providers.environmentVariable("AKSHAR_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
    val releaseKeystorePassword = providers.environmentVariable("AKSHAR_KEYSTORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = providers.environmentVariable("AKSHAR_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = providers.environmentVariable("AKSHAR_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val releaseKeystoreFile = releaseKeystorePath?.let { file(it) }
    val hasAksharReleaseSigning = releaseKeystoreFile != null &&
        releaseKeystoreFile.isFile &&
        releaseKeystorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

    signingConfigs {
        if (hasAksharReleaseSigning) {
            create("aksharRelease") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        named("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug+${getGitCommitHash(short = true).get()}"

            isDebuggable = true
            isJniDebuggable = false
        }

        create("beta") {
            applicationIdSuffix = ".beta"
            versionNameSuffix = projectVersionNameSuffix

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        named("release") {
            versionNameSuffix = projectVersionNameSuffix
            if (hasAksharReleaseSigning) {
                signingConfig = signingConfigs.getByName("aksharRelease")
            }

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        create("benchmark") {
            initWith(getByName("release"))

            applicationIdSuffix = ".bench"
            versionNameSuffix = "-bench+${getGitCommitHash(short = true).get()}"

            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    lint {
        baseline = file("lint.xml")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

aboutLibraries {
    collect {
        configPath = file("src/main/config")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
}

// Robolectric would download its Android jar itself while the tests run, without a retry or a cache,
// and one failed request fails the build. Gradle resolves the jar instead and the tests stay offline.
val robolectricSdk = configurations.create("robolectricSdk") {
    isCanBeConsumed = false
    isTransitive = false
}
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")
val syncRobolectricSdk = tasks.register<Sync>("syncRobolectricSdk") {
    from(robolectricSdk)
    into(robolectricSdkDir)
}

tasks.withType<Test> {
    dependsOn(syncRobolectricSdk)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
    testLogging {
        events = setOf(TestLogEvent.FAILED, TestLogEvent.PASSED, TestLogEvent.SKIPPED)
    }
    useJUnitPlatform()
}

kover {
    useJacoco()
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    testImplementation(composeBom)
    // androidTestImplementation(composeBom)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.collection.ktx)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.emoji2)
    implementation(libs.androidx.emoji2.views)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.window.core)
    implementation(libs.cache4k)
    implementation(libs.kotlin.reflect)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mikepenz.aboutlibraries.core)
    implementation(libs.mikepenz.aboutlibraries.compose)
    implementation(libs.patrickgold.compose.tooltip)
    implementation(libs.patrickgold.jetpref.datastore.model)
    ksp(libs.patrickgold.jetpref.datastore.model.processor)
    implementation(libs.patrickgold.jetpref.datastore.ui)
    implementation(libs.patrickgold.jetpref.material.ui)

    implementation(projects.core.nepaliLinguistics)
    implementation(projects.lib.android)
    implementation(projects.lib.color)
    implementation(projects.lib.compose)
    implementation(projects.lib.kotlin)
    implementation(projects.lib.native)
    implementation(projects.lib.snygg)

    // ONNX Runtime, every edition: it runs the transliteration model, and in the Offline Complete and
    // Full Editions the Shrota voice model too. It declares no permission: the Strict Offline
    // Edition still has neither INTERNET nor RECORD_AUDIO, and no edition has INTERNET.
    implementation(libs.onnxruntime.android)

    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit4)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    robolectricSdk(libs.robolectric.android.all)
    testImplementation(libs.turbine)
    testRuntimeOnly(libs.junit.vintage.engine)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.espresso.core)
}

fun getGitCommitHash(short: Boolean = false): Provider<String> {
    if (!File(".git").exists()) {
        return providers.provider { "null" }
    }

    val execProvider = providers.exec {
        if (short) {
            commandLine("git", "rev-parse", "--short", "HEAD")
        } else {
            commandLine("git", "rev-parse", "HEAD")
        }
    }
    return execProvider.standardOutput.asText.map { it.trim() }
}

abstract class ExportSbomDependencyGraphTask : DefaultTask() {
    @get:Input
    abstract val variantName: Property<String>

    @get:Input
    abstract val flavorName: Property<String>

    @get:Input
    abstract val buildTypeName: Property<String>

    @get:Input
    abstract val applicationId: Property<String>

    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val rootComponent: Property<ResolvedComponentResult>

    @get:Internal
    abstract val resolvedArtifacts: SetProperty<ResolvedArtifactResult>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifactFiles: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun export() {
        data class ArtifactDigest(
            val fileName: String,
            val sha256: String,
            val sizeBytes: Long,
        )

        val digestsByModule = sortedMapOf<String, MutableList<ArtifactDigest>>()
        for (artifact in resolvedArtifacts.get()) {
            val compId = artifact.id.componentIdentifier
            if (compId is ModuleComponentIdentifier) {
                val file = artifact.file
                if (file.isFile) {
                    val coord = "${compId.group}:${compId.module}:${compId.version}"
                    val digest = ArtifactDigest(
                        fileName = file.name,
                        sha256 = sha256Hex(file),
                        sizeBytes = file.length(),
                    )
                    digestsByModule.getOrPut(coord) { mutableListOf() }.add(digest)
                }
            }
        }
        digestsByModule.values.forEach { list ->
            list.sortWith(compareBy<ArtifactDigest> { it.fileName }.thenBy { it.sha256 })
        }

        val mavenModules = sortedMapOf<String, Triple<String, String, String>>()
        val projectModules = sortedSetOf<String>()
        val edges = sortedMapOf<String, MutableSet<String>>()
        val visited = hashSetOf<String>()

        fun componentKey(comp: ResolvedComponentResult): String {
            return when (val id = comp.id) {
                is ModuleComponentIdentifier -> "maven:${id.group}:${id.module}:${id.version}"
                is ProjectComponentIdentifier -> "project:${id.buildTreePath}"
                else -> "other:${id.displayName}"
            }
        }

        fun visit(comp: ResolvedComponentResult) {
            val key = componentKey(comp)
            if (!visited.add(key)) return
            when (val id = comp.id) {
                is ModuleComponentIdentifier -> {
                    val coord = "${id.group}:${id.module}:${id.version}"
                    mavenModules[coord] = Triple(id.group, id.module, id.version)
                }
                is ProjectComponentIdentifier -> {
                    projectModules.add(id.buildTreePath)
                }
            }
            val depSet = edges.getOrPut(key) { sortedSetOf() }
            for (dep in comp.dependencies) {
                if (dep is ResolvedDependencyResult && !dep.isConstraint) {
                    val target = dep.selected
                    val targetKey = componentKey(target)
                    if (targetKey != key) {
                        depSet.add(targetKey)
                    }
                    visit(target)
                }
            }
        }

        val root = rootComponent.get()
        visit(root)

        val outFile = outputFile.get().asFile
        outFile.parentFile.mkdirs()
        val sb = StringBuilder(65536)
        sb.append("{\n")
        sb.append("  \"schema_version\": \"1.0.0\",\n")
        sb.append("  \"variant\": ").append(jsonString(variantName.get())).append(",\n")
        sb.append("  \"flavor\": ").append(jsonString(flavorName.get())).append(",\n")
        sb.append("  \"build_type\": ").append(jsonString(buildTypeName.get())).append(",\n")
        sb.append("  \"is_offline_edition\": ").append(flavorName.get() == "offline").append(",\n")
        sb.append("  \"application_id\": ").append(jsonString(applicationId.get())).append(",\n")
        sb.append("  \"version_name\": ").append(jsonString(versionName.get())).append(",\n")
        sb.append("  \"version_code\": ").append(versionCode.get()).append(",\n")
        sb.append("  \"root_key\": ").append(jsonString(componentKey(root))).append(",\n")

        sb.append("  \"project_modules\": [\n")
        projectModules.forEachIndexed { idx, path ->
            sb.append("    ").append(jsonString(path))
            if (idx + 1 < projectModules.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")

        sb.append("  \"maven_dependencies\": [\n")
        val moduleEntries = mavenModules.entries.toList()
        moduleEntries.forEachIndexed { idx, (coord, triple) ->
            val (group, artifact, version) = triple
            val digests = digestsByModule[coord].orEmpty()
            val primary = digests.firstOrNull()
            sb.append("    {\n")
            sb.append("      \"coordinate\": ").append(jsonString(coord)).append(",\n")
            sb.append("      \"group\": ").append(jsonString(group)).append(",\n")
            sb.append("      \"artifact\": ").append(jsonString(artifact)).append(",\n")
            sb.append("      \"version\": ").append(jsonString(version)).append(",\n")
            sb.append("      \"file\": ").append(if (primary != null) jsonString(primary.fileName) else "null").append(",\n")
            sb.append("      \"sha256\": ").append(if (primary != null) jsonString(primary.sha256) else "null").append(",\n")
            sb.append("      \"size_bytes\": ").append(primary?.sizeBytes ?: 0L).append("\n")
            sb.append("    }")
            if (idx + 1 < moduleEntries.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")

        sb.append("  \"dependency_graph\": {\n")
        val edgeEntries = edges.entries.toList()
        edgeEntries.forEachIndexed { idx, (fromKey, targets) ->
            sb.append("    ").append(jsonString(fromKey)).append(": [")
            targets.forEachIndexed { tIdx, target ->
                if (tIdx > 0) sb.append(", ")
                sb.append(jsonString(target))
            }
            sb.append("]")
            if (idx + 1 < edgeEntries.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  }\n")
        sb.append("}\n")
        outFile.writeText(sb.toString(), Charsets.UTF_8)
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun jsonString(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) {
                    out.append("\\u%04x".format(ch.code))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
        return out.toString()
    }
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        // ONNX Runtime is a large native library and every edition carries it. Store native libraries
        // compressed in the APKs and ship the runtime for ARM devices only; on other ABIs voice typing
        // and neural transliteration report themselves as unsupported and the keyboard types with its
        // rule engine. Pass -Pakshar.voice.x86=true to keep the x86 libraries for emulator testing.
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
        if (providers.gradleProperty("akshar.voice.x86").orNull != "true") {
            variant.packaging.jniLibs.excludes.addAll(
                "**/x86/libonnxruntime*.so",
                "**/x86_64/libonnxruntime*.so",
            )
        }
        val variantCap = variant.name.replaceFirstChar { it.uppercaseChar() }
        val artifactCollection = variant.runtimeConfiguration.incoming.artifactView {
            isLenient = true
        }.artifacts
        tasks.register<ExportSbomDependencyGraphTask>("exportSbomGraph$variantCap") {
            group = "verification"
            description = "Exports the resolved runtime dependency graph and artifact SHA-256 hashes for ${variant.name} CycloneDX SBOM generation."
            variantName.set(variant.name)
            flavorName.set(variant.flavorName.orEmpty())
            buildTypeName.set(variant.buildType.orEmpty())
            applicationId.set(variant.applicationId)
            versionName.set(projectVersionName)
            versionCode.set(projectVersionCode.toInt())
            rootComponent.set(variant.runtimeConfiguration.incoming.resolutionResult.rootComponent)
            resolvedArtifacts.set(artifactCollection.resolvedArtifacts)
            artifactFiles.from(artifactCollection.artifactFiles)
            outputFile.set(layout.buildDirectory.file("reports/sbom/gradle-deps-${variant.name}.json"))
        }
    }
}

// Packaging guard. Every file of the asset folders must be declared in docs/ASSET_PROVENANCE.json
// (bundled_asset_groups) and match none of its forbidden or raw-export patterns; anything else stops
// the build before it is packaged. CI applies the complete rules, the manifest and distribution
// class of every model, count and table file included, to the built APK and AAB files
// (scripts/ci/check_private_corpus.py --archives). The local-only overlay of
// -Pakshar.localNepaliAkd is not declared on purpose: a package that holds it fails that check.
val verifyPackagedAssets = tasks.register("verifyPackagedAssets") {
    group = "verification"
    description = "Fails when an asset is not declared in docs/ASSET_PROVENANCE.json or is of a forbidden kind."
    val recordFile = rootProject.file("docs/ASSET_PROVENANCE.json")
    val record = JsonSlurper().parse(recordFile) as Map<*, *>
    val declared = (record["bundled_asset_groups"] as List<*>)
        .flatMap { (it as Map<*, *>)["asset_globs"] as List<*> }
        .map { it.toString() }
    val refused = ((record["forbidden_asset_globs"] as List<*>) + (record["raw_export_file_globs"] as List<*>))
        .map { it.toString() }
    val assetDirs = listOf("src/main/assets", "src/shrota/assets", neuralModelAssetRoot, neuralSelfTestAssetRoot)
        .map { file(it) }
    val undeclaredFiles = files(assetDirs.map { fileTree(it) { exclude(declared) } })
    val refusedFiles = files(assetDirs.map { fileTree(it) { include(refused) } })
    inputs.file(recordFile)
    inputs.files(assetDirs)
    doLast {
        // A folder that does not exist yields no files: an edition without voice assets cannot fail here.
        val undeclared = undeclaredFiles.files.map { "unexpected-asset: ${it.path} (no group declares it)" }
        val forbidden = refusedFiles.files.map { "forbidden-asset: ${it.path} (forbidden pattern or export type)" }
        val problems = undeclared + forbidden
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Assets that must not be packaged; rule, file and reason (record: docs/ASSET_PROVENANCE.json):\n" +
                    problems.sorted().joinToString("\n")
            )
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyPackagedAssets) }
