import rs.wings.build.CargoWorkspace

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.android.kmp.library)
	alias(libs.plugins.ktlint)
}

val workspace = rootProject.layout.projectDirectory.dir("rust")
val cargoTarget = CargoWorkspace.targetDirectory(providers, workspace)
val controllerLibrary = cargoTarget.map { it.resolve("release/${System.mapLibraryName("wings_controller")}") }
val buildControllerLibrary =
	tasks.register<Exec>("buildControllerLibrary") {
		workingDir(workspace)
		environment("RUSTC_BOOTSTRAP", "1")
		environment("AWS_LC_SYS_PREBUILT_NASM", "1")
		commandLine("cargo", "build", "--locked", "--release", "-p", "wings-controller")
	}

configurations.consumable("desktopNative") {
	outgoing.artifact(controllerLibrary) { builtBy(buildControllerLibrary) }
}

val generatedBindings = layout.buildDirectory.dir("generated/uniffi/kotlin")
val generateControllerBindings =
	tasks.register<Exec>("generateControllerBindings") {
		dependsOn(buildControllerLibrary)
		inputs.file(controllerLibrary)
		inputs.files(workspace.file("Cargo.lock"), workspace.file("wings-controller/uniffi.toml"), workspace.file("wings-bindgen/src/main.rs"))
		outputs.dir(generatedBindings)
		workingDir(workspace)
		doFirst {
			commandLine("cargo", "run", "--locked", "-p", "wings-bindgen", "--", "generate")
			args(controllerLibrary.get().absolutePath, "--language", "kotlin", "--no-format", "--metadata-no-deps")
			args("--out-dir", generatedBindings.get().asFile.absolutePath)
		}
	}

kotlin {
	jvmToolchain(25)
	jvm()
	android {
		namespace = "rs.wings.controller"
		compileSdk {
			version =
				release(providers.gradleProperty("wingsCompileSdk").get().toInt()) {
					minorApiLevel = providers.gradleProperty("wingsCompileSdkMinor").get().toInt()
				}
		}
		minSdk = providers.gradleProperty("wingsMinSdk").get().toInt()
		localDependencySelection { selectBuildTypeFrom.set(listOf("debug", "release")) }
		withHostTest {}
	}

	sourceSets {
		commonMain.dependencies { api(project(":shared")) }
		commonTest.dependencies { implementation(kotlin("test")) }

		// Compile the adapter separately against each host's generated UniFFI types.
		named("androidMain") {
			kotlin.srcDir("src/hostMain/kotlin")
			// The app packages its own matching Android build variant.
			dependencies { compileOnly(project(":android-bindings")) }
		}
		named("androidHostTest") {
			kotlin.srcDir("src/hostTest/kotlin")
			dependencies { implementation(project(":android-bindings")) }
		}
		named("jvmMain") {
			kotlin.srcDir("src/hostMain/kotlin")
			kotlin.srcDir(generateControllerBindings)
			dependencies { api("net.java.dev.jna:jna:5.19.1") }
		}
		named("jvmTest") { kotlin.srcDir("src/hostTest/kotlin") }
	}
}

ktlint {
	filter { exclude("**/uniffi/**") }
}
