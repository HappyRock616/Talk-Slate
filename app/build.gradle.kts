import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// Release signing reads an untracked keystore.properties next to
// settings.gradle.kts. Without it the release build is signed with the debug
// key, which is enough for private testing.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

// Exact versions of every library: app/gradle.lockfile. DependencyDenylistTest
// reads it, so an analytics or ad library can't come in through another one.
// After changing a dependency: gradlew :app:dependencies --write-locks
dependencyLocking {
    lockAllConfigurations()
}

android {
    namespace = "app.talkslate.tts"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    defaultConfig {
        applicationId = "app.talkslate.tts"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // One architecture: every phone fast enough for the model has it.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo { include = false }
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        localeFilters += "en"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("com.google.dagger:hilt-android:2.54")
    ksp("com.google.dagger:hilt-android-compiler:2.54")

    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Runs the model. Keep below 1.29: from there on it phones home
    // (ai.onnxruntime.TelemetryInitializer).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.26.0")

    // The media session behind the playback notification.
    implementation("androidx.media:media:1.7.0")

    // The Reader: article text out of a web page, parsed on the phone.
    implementation("com.github.dankito:Readability4J:1.0.8")
    implementation("org.jsoup:jsoup:1.23.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.5.0")
}

tasks.withType<Test>().configureEach {
    useJUnit()
    maxHeapSize = "2g"
    systemProperty("java.io.tmpdir", temporaryDir.absolutePath)
    // DependencyDenylistTest reads it.
    inputs.file("gradle.lockfile").withPathSensitivity(PathSensitivity.RELATIVE)
}

// The app shows PRIVACY.md, CREDITS.md and LICENSES: one copy of each, in the repo root.
abstract class CopyDocuments : DefaultTask() {
    @get:InputFiles abstract val source: ConfigurableFileCollection
    @get:InputDirectory abstract val licenses: DirectoryProperty
    @get:OutputDirectory abstract val into: DirectoryProperty

    @TaskAction
    fun copy() {
        for (f in source) f.copyTo(into.get().file(f.name).asFile, overwrite = true)
        licenses.get().asFile.copyRecursively(into.get().dir("licenses").asFile, overwrite = true)
    }
}

// The merged manifest may declare only what manifest-allowlist.txt names, so a
// library can't quietly add a permission or a start-up component.
abstract class ManifestAllowlist : DefaultTask() {
    @get:InputFile abstract val manifest: RegularFileProperty
    @get:InputFile abstract val allowlist: RegularFileProperty
    @get:Input abstract val applicationId: Property<String>
    @get:Input abstract val debug: Property<Boolean>

    @TaskAction
    fun check() {
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest.get().asFile)
        val found = sortedSetOf<String>()
        for (tag in listOf("uses-permission", "uses-permission-sdk-23", "permission", "provider", "receiver", "service", "activity")) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val name = nodes.item(i).attributes.getNamedItem("android:name").nodeValue
                found += "$tag $name"
            }
        }
        val allowed = allowlist.get().asFile.readLines()
            .map { it.substringBefore('#').trim().replace("\${applicationId}", applicationId.get()) }.filter { it.isNotEmpty() }
            .filter { debug.get() || !it.endsWith(" debug") }.map { it.removeSuffix(" debug") }.toSortedSet()
        val extra = found - allowed
        val gone = allowed - found
        if (extra.isNotEmpty() || gone.isNotEmpty()) {
            throw GradleException("The merged manifest and app/manifest-allowlist.txt differ.\nNot allowed: $extra\nNo longer there: $gone")
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val documents = tasks.register<CopyDocuments>("copy${name}Documents") {
            source.from(rootProject.file("PRIVACY.md"), rootProject.file("CREDITS.md"))
            licenses.set(rootProject.file("LICENSES"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(documents, CopyDocuments::into)
        val check = tasks.register<ManifestAllowlist>("check${name}Allowlist") {
            manifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            allowlist.set(layout.projectDirectory.file("manifest-allowlist.txt"))
            applicationId.set(variant.applicationId)
            debug.set(variant.buildType == "debug")
        }
        afterEvaluate { tasks.named("assemble$name") { dependsOn(check) } }
    }
}
