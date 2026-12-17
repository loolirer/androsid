import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

abstract class BuildProot @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile
    abstract val script: RegularFileProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        exec.exec {
            environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.absolutePath)
            commandLine("bash", script.get().asFile.absolutePath, outputDir.get().asFile.absolutePath)
        }
    }
}

abstract class BuildRootfs @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile
    abstract val script: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        exec.exec {
            commandLine("bash", script.get().asFile.absolutePath, outputDir.get().asFile.absolutePath)
        }
    }
}

android {
    namespace = "com.androsid"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.androsid"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

val buildProot = tasks.register<BuildProot>("buildProot") {
    script.set(rootProject.layout.projectDirectory.file("proot/build.sh"))
    ndkVersion.set(android.ndkVersion)
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    outputDir.set(layout.buildDirectory.dir("proot"))
}

val repoRoot = rootProject.layout.projectDirectory.dir("..")

val buildRootfs = tasks.register<BuildRootfs>("buildRootfs") {
    script.set(repoRoot.file("docker/build.sh"))
    sources.from(repoRoot.asFileTree.matching {
        include("docker/**", "android_bridge/**", "android_interfaces/**")
        exclude("**/__pycache__/**", "**/*.pyc", "**/*.md")
    })
    outputDir.set(layout.buildDirectory.dir("rootfs"))
}

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(buildProot, BuildProot::outputDir)
    variant.sources.assets?.addGeneratedSourceDirectory(buildRootfs, BuildRootfs::outputDir)
}

dependencies {
    val cameraxVersion = "1.4.0"

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.6")

    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
}
