import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractCreateDistributableTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import rs.wings.build.CargoWorkspace
import java.util.zip.ZipFile

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.kotlin.compose)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.compose.multiplatform)
	alias(libs.plugins.compose.desktop.native.bridge)
	alias(libs.plugins.ktlint)
}

val wingsVersion = providers.gradleProperty("wingsVersion").get()
val generatedVersionDir = layout.buildDirectory.dir("generated/version/kotlin")
val generateVersion =
	tasks.register("generateVersion") {
		val file = generatedVersionDir.map { it.file("rs/wings/desktop/DesktopVersion.kt") }
		inputs.property("wingsVersion", wingsVersion)
		outputs.dir(generatedVersionDir)
		doLast {
			val target = file.get().asFile
			target.parentFile.mkdirs()
			target.writeText(
				"""
				package rs.wings.desktop

				internal const val desktopVersion: String = "$wingsVersion"
				""".trimIndent() + "\n",
			)
		}
	}

val preparedComposeResources = layout.buildDirectory.dir("generated/composeResources")
val prepareComposeResources =
	tasks.register<Sync>("prepareComposeResources") {
		from(layout.projectDirectory.dir("src/commonMain/composeResources"))
		from(rootProject.file("assets/wings.png")) {
			into("files")
		}
		into(preparedComposeResources)
	}

val desktopJdk =
	javaToolchains
		.launcherFor {
			languageVersion.set(JavaLanguageVersion.of(25))
			vendor.set(JvmVendorSpec.JETBRAINS)
		}.map { it.metadata.installationPath }

val desktopNative =
	configurations.create("desktopNative") {
		isCanBeConsumed = false
		isTransitive = false
	}

kotlin {
	jvmToolchain {
		languageVersion.set(JavaLanguageVersion.of(25))
		vendor.set(JvmVendorSpec.JETBRAINS)
	}
	jvm()
	macosArm64()
	linuxX64 {
		binaries.all {
			// Skiko 0.156.1's GLX loader only checks for a current context and resolves GL functions.
			// Ask SDL for both so the same Skia code works with Wayland/EGL and X11/GLX.
			linkerOpts(
				"--wrap=glXGetCurrentContext",
				"--defsym=__wrap_glXGetCurrentContext=SDL_GL_GetCurrentContext",
				"--wrap=glXGetProcAddress",
				"--defsym=__wrap_glXGetProcAddress=SDL_GL_GetProcAddress",
			)
			// Drop unused Konan sysroot DT_NEEDED entries such as libcrypt.so.1 on modern Linux distros.
			linkerOpts("--as-needed")
			// Fedora/Arch/NixOS FHS hosts place X11, OpenGL, and fontconfig in /usr/lib64.
			if (file("/usr/lib64").isDirectory) {
				linkerOpts("-L/usr/lib64")
			}
		}
	}
	mingwX64()
	@OptIn(ExperimentalKotlinGradlePluginApi::class)
	applyDefaultHierarchyTemplate {
		common {
			group("native") {
				group("posix") {
					group("linux") {
						withLinux()
					}
					group("macos") {
						withMacos()
					}
				}
			}
		}
	}

	sourceSets {
		commonMain {
			kotlin.srcDir(generateVersion)
			kotlin.srcDir(rootProject.file("shared/src/composeMain/kotlin"))
			dependencies {
				implementation(project(":shared"))
				implementation(libs.desktop.runtime)
				implementation(libs.desktop.ui)
				implementation(libs.desktop.ui.graphics)
				implementation(libs.desktop.ui.text)
				implementation(libs.desktop.ui.unit)
				implementation(libs.desktop.ui.geometry)
				implementation(libs.desktop.foundation)
				implementation(libs.desktop.foundation.layout)
				implementation(libs.desktop.material3)
				implementation(libs.material.color.utilities)
				implementation(libs.androidx.window.core)
				implementation(libs.desktop.resources)
				implementation(libs.kotlinx.serialization.json)
			}
		}
		commonTest.dependencies {
			implementation(kotlin("test"))
			implementation(libs.kotlinx.coroutines.test)
		}
		jvmMain.dependencies {
			implementation(project(":controller"))
			implementation(compose.desktop.currentOs)
			implementation(libs.jbr.api)
		}
		jvmTest.dependencies {
			implementation(kotlin("test-junit"))
			implementation(libs.desktop.ui.test)
		}
		nativeMain.dependencies {
			implementation(libs.desktop.native.window)
		}
	}
}

dependencies {
	desktopNative(project(path = ":controller", configuration = "desktopNative"))
}

compose.resources {
	packageOfResClass = "rs.wings.desktop.resources"
	customDirectory(
		sourceSetName = "commonMain",
		directoryProvider = prepareComposeResources.map { layout.projectDirectory.dir(it.destinationDir.path) },
	)
}

ktlint {
	filter {
		exclude("**/rs/wings/desktop/resources/**")
		exclude { it.file.path.contains("/build/generated/") || it.file.path.contains("\\build\\generated\\") }
	}
}

val workspace = rootProject.layout.projectDirectory.dir("rust")
val isWindows = System.getProperty("os.name").startsWith("Windows")
val executable = if (isWindows) "wings-desktop-core.exe" else "wings-desktop-core"
val coreBinary = CargoWorkspace.targetDirectory(providers, workspace).map { it.resolve("desktop-release/$executable") }
val buildDesktopCore =
	tasks.register<Exec>("buildDesktopCore") {
		workingDir(workspace)
		environment("RUSTC_BOOTSTRAP", "1")
		environment("AWS_LC_SYS_PREBUILT_NASM", "1")
		commandLine("cargo", "build", "--locked", "--profile", "desktop-release", "-p", "wings-desktop-core")
	}

val desktopResources = layout.buildDirectory.dir("nativeResources")
val stageDesktopCore =
	tasks.register<Sync>("stageDesktopCore") {
		dependsOn(buildDesktopCore)
		from(desktopNative)
		from(coreBinary) { filePermissions { unix("755") } }
		if (executable.endsWith(".exe")) {
			// The Rust process loads its own MSVC runtime, independently of the JVM launcher.
			from(desktopJdk.map { it.dir("bin") }) { include("vcruntime140*.dll") }
		}
		into(desktopResources.map { it.dir("common") })
	}

val packagedResources =
	when {
		executable.endsWith(".exe") -> "Wings/app/resources"
		System.getProperty("os.name").startsWith("Mac") -> "Wings.app/Contents/app/resources"
		else -> "Wings/lib/app/resources"
	}

// The public latest build can change while wingsVersion stays the same.
val msiResources = layout.buildDirectory.dir("msiResources")
val prepareMsiResources =
	tasks.register("prepareMsiResources") {
		val jpackageModule = desktopJdk.map { it.file("jmods/jdk.jpackage.jmod") }
		inputs.file(jpackageModule)
		val template = msiResources.map { it.file("main.wxs") }
		outputs.file(template)
		doLast {
			val source =
				ZipFile(jpackageModule.get().asFile).use { jmod ->
					val entry = jmod.getEntry("classes/jdk/jpackage/internal/resources/main.wxs")
					jmod.getInputStream(entry).bufferedReader().use { it.readText() }
				}
			val productId = "Id=\"\$(var.JpProductCode)\""
			val upgradeLimit = "IncludeMaximum=\"\$(var.JpUpgradeVersionOnlyDetectUpgrade)\""
			check(productId in source && upgradeLimit in source) { "Unexpected jpackage WiX upgrade template" }
			template.get().asFile.writeText(source.replace(productId, "Id=\"*\"").replace(upgradeLimit, "IncludeMaximum=\"yes\""))
		}
	}

tasks.withType<AbstractJPackageTask>().configureEach {
	if (isWindows && targetFormat == TargetFormat.Msi) {
		inputs.files(prepareMsiResources)
		freeArgs.addAll("--resource-dir", msiResources.get().asFile.absolutePath)
	}
	if (targetFormat == TargetFormat.AppImage) {
		// A change to the core alone must invalidate the cached jpackage image.
		inputs.files(stageDesktopCore)
		if (!executable.endsWith(".exe")) {
			// Compose copies app resources as data files and drops the executable bit.
			val packagedCore = destinationDir.file("$packagedResources/$executable")
			doLast {
				val core = packagedCore.get().asFile
				check(core.setExecutable(true, false)) { "Cannot mark $core executable" }
			}
		}
	}
}

tasks.named<Test>("jvmTest") {
	val image = tasks.named<AbstractCreateDistributableTask>("createDistributable")
	val resources = image.flatMap { it.destinationDir.dir(packagedResources) }
	inputs.dir(resources)
	systemProperty("compose.application.resources.dir", resources.get().asFile.absolutePath)
}

tasks.register("test") {
	dependsOn("jvmTest")
}

tasks.matching { it.name == "mingwX64Test" }.configureEach {
	dependsOn("provisionSkikoDllReleaseMingwX64", "provisionSkikoIcuReleaseMingwX64")
	doFirst {
		val source =
			layout.buildDirectory
				.dir("bin/mingwX64/releaseExecutable")
				.get()
				.asFile
		val target =
			layout.buildDirectory
				.dir("bin/mingwX64/debugTest")
				.get()
				.asFile
		target.mkdirs()
		listOf("skiko-windows-x64.dll", "icudtl.dat").forEach { name ->
			source.resolve(name).copyTo(target.resolve(name), overwrite = true)
		}
	}
}

compose.desktop {
	native {
		entryPoint = "rs.wings.desktop.main"
		icon {
			light.from(rootProject.file("assets/wings.png"))
		}
	}
	application {
		javaHome = desktopJdk.get().asFile.absolutePath
		mainClass = "rs.wings.desktop.MainKt"
		jvmArgs("--enable-native-access=ALL-UNNAMED")
		nativeDistributions {
			targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
			packageName = "Wings"
			packageVersion = wingsVersion
			// Compose requires a positive major for DMG. Keep the mapping monotonic across releases.
			macOS.packageVersion = "${wingsVersion.substringBefore('.').toInt() + 1}.${wingsVersion.substringAfter('.')}"
			macOS.bundleID = "rs.wings.desktop"
			macOS.iconFile.set(project.file("icons/wings.icns"))
			linux.packageName = "wings"
			linux.iconFile.set(rootProject.file("assets/wings.png"))
			windows {
				iconFile.set(project.file("icons/wings.ico"))
				// Keep upgrades compatible with the MSI already published on GitHub.
				upgradeUuid = "85ff7d9f-8280-3f6e-98b6-f96891505439"
				menu = true
				menuGroup = "Wings"
				shortcut = true
			}
			modules("java.net.http", "java.prefs", "jdk.unsupported")
			appResourcesRootDir.set(stageDesktopCore.map { desktopResources.get() })
		}
	}
}
