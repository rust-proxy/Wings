import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractCreateDistributableTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import rs.wings.build.CargoWorkspace
import java.util.zip.ZipFile

plugins {
	alias(libs.plugins.kotlin.jvm)
	alias(libs.plugins.kotlin.compose)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.compose.multiplatform)
	alias(libs.plugins.ktlint)
}

kotlin {
	jvmToolchain {
		languageVersion.set(JavaLanguageVersion.of(25))
		vendor.set(JvmVendorSpec.JETBRAINS)
	}
}

val desktopJdk = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath }

val desktopNative =
	configurations.create("desktopNative") {
		isCanBeConsumed = false
		isTransitive = false
	}

dependencies {
	implementation(project(":controller"))
	desktopNative(project(path = ":controller", configuration = "desktopNative"))
	implementation(project(":shared"))
	implementation(compose.desktop.currentOs)
	implementation(libs.desktop.material3)
	implementation(libs.androidx.window.core)
	implementation(libs.jbr.api)
	implementation(libs.desktop.resources)
	implementation(libs.kotlinx.serialization.json)
	testImplementation(kotlin("test-junit"))
	testImplementation(libs.desktop.ui.test)
}

compose.resources {
	packageOfResClass = "rs.wings.desktop.resources"
}

ktlint {
	filter {
		exclude("**/rs/wings/desktop/resources/**")
	}
}

val wingsVersion = providers.gradleProperty("wingsVersion").get()
val generateVersion by tasks.registering {
	val file = layout.buildDirectory.file("generated/version/wings-version.txt")
	inputs.property("wingsVersion", wingsVersion)
	outputs.file(file)
	doLast {
		file.get().asFile.writeText(wingsVersion)
	}
}

tasks.processResources {
	from(generateVersion)
	from(rootProject.file("assets/wings.png"))
}

val workspace = rootProject.layout.projectDirectory.dir("rust")
val isWindows = System.getProperty("os.name").startsWith("Windows")
val executable = if (isWindows) "wings-desktop-core.exe" else "wings-desktop-core"
val coreBinary = CargoWorkspace.targetDirectory(providers, workspace).map { it.resolve("release/$executable") }
val buildDesktopCore =
	tasks.register<Exec>("buildDesktopCore") {
		workingDir(workspace)
		environment("RUSTC_BOOTSTRAP", "1")
		environment("AWS_LC_SYS_PREBUILT_NASM", "1")
		commandLine("cargo", "build", "--locked", "--release", "-p", "wings-desktop-core")
	}

val desktopResources = layout.buildDirectory.dir("nativeResources")
val stageDesktopCore by tasks.registering(Sync::class) {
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
val prepareMsiResources by tasks.registering {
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

tasks.test {
	val image = tasks.named<AbstractCreateDistributableTask>("createDistributable")
	val resources = image.flatMap { it.destinationDir.dir(packagedResources) }
	inputs.dir(resources)
	systemProperty("compose.application.resources.dir", resources.get().asFile.absolutePath)
}

compose.desktop {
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
