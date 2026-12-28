plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.foodlog"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "app.foodlog"
        targetSdk = 37
        versionCode = 2
        versionName = "1.0"
        // A second copy with its own empty log, for trying things out: -PtestCopy
        if (project.hasProperty("testCopy")) applicationIdSuffix = ".test"
    }
    // Same app id and key, so a phone that gets a newer Android can move from lite to full and keep its log.
    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            minSdk = 33
            ndk { abiFilters += "arm64-v8a" }
        }
        // Android 9 to 12, also on 32-bit phones, without Health Connect. -Pemulator adds PC emulators.
        create("lite") {
            minSdk = 28
            versionCode = 4
            versionName = "1.0.2"
            versionNameSuffix = "-lite"
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            if (project.hasProperty("emulator")) ndk { abiFilters += listOf("x86", "x86_64") }
        }
    }
    lint { checkOnly += "NewApi" }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Personal build. Use your own key before publishing anywhere.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
}

// Builds the Rust core for each kind of processor and hands the .so files to the app.
abstract class CargoBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val crate: DirectoryProperty
    @get:Internal abstract val targetDir: DirectoryProperty
    @get:Input abstract val ndk: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun build() {
        val windows = System.getProperty("os.name").startsWith("Windows")
        val host = when {
            windows -> "windows-x86_64"
            System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val bin = "${ndk.get()}/toolchains/llvm/prebuilt/$host/bin"
        val cargo = File(System.getProperty("user.home"), ".cargo/bin/cargo" + if (windows) ".exe" else "")
        out.get().asFile.deleteRecursively()
        for (abi in abis.get()) {
            // Rust's name for the processor, and clang's
            val (target, tool) = when (abi) {
                "arm64-v8a" -> "aarch64-linux-android" to "aarch64-linux-android"
                "armeabi-v7a" -> "armv7-linux-androideabi" to "armv7a-linux-androideabi"
                "x86" -> "i686-linux-android" to "i686-linux-android"
                "x86_64" -> "x86_64-linux-android" to "x86_64-linux-android"
                else -> error("Unknown processor: $abi")
            }
            val clang = "$bin/$tool${minSdk.get()}-clang" + if (windows) ".cmd" else ""
            val name = target.replace('-', '_')
            exec.exec {
                workingDir(crate)
                environment("CARGO_TARGET_${name.uppercase()}_LINKER", clang)
                environment("CC_$name", clang)
                environment("AR_$name", "$bin/llvm-ar" + if (windows) ".exe" else "")
                environment("CARGO_TARGET_DIR", targetDir.get().asFile.path)
                // Keeps the builder's home folder (and user name) out of the finished library.
                environment("CARGO_ENCODED_RUSTFLAGS", "--remap-path-prefix=${System.getProperty("user.home")}=/build")
                environment("PATH", cargo.parent + File.pathSeparator + System.getenv("PATH"))
                commandLine(cargo.path, "build", "--release", "--lib", "--target", target)
            }
            targetDir.file("$target/release/libfoodcore.so").get().asFile.copyTo(out.file("$abi/libfoodcore.so").get().asFile, overwrite = true)
        }
    }
}

androidComponents.onVariants { variant ->
    val edition = variant.flavorName!!
    val build = tasks.register<CargoBuild>("cargoBuild" + variant.name.replaceFirstChar { it.uppercase() }) {
        val core = rootProject.layout.projectDirectory.dir("core")
        crate = core
        sources.from(core.dir("src"), core.file("Cargo.toml"), core.file("Cargo.lock"))
        targetDir = layout.buildDirectory.dir("cargo-$edition")
        ndk = androidComponents.sdkComponents.ndkDirectory.map { it.asFile.path }
        minSdk = variant.minSdk.apiLevel
        abis = buildList {
            add("arm64-v8a")
            if (edition == "lite") add("armeabi-v7a")
            if (edition == "lite" && project.hasProperty("emulator")) addAll(listOf("x86", "x86_64"))
        }
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(build, CargoBuild::out)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    "fullImplementation"("androidx.health.connect:connect-client:1.1.0")
    implementation("com.google.android.gms:play-services-fitness:21.2.0")
}
