import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractCreateDistributableTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import rs.wings.build.CargoWorkspace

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

dependencies {
	implementation(project(":shared"))
	implementation(compose.desktop.currentOs)
	implementation(libs.desktop.material3)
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

tasks.processResources {
	from(rootProject.file("app/src/main/ic_launcher-playstore.png")) { rename { "wings.png" } }
}

val workspace = rootProject.layout.projectDirectory.dir("uniffi")
val executable = if (System.getProperty("os.name").startsWith("Windows")) "wings-desktop-core.exe" else "wings-desktop-core"
val coreBinary = CargoWorkspace.targetDirectory(providers, workspace).map { it.resolve("release/$executable") }
val buildDesktopCore by tasks.registering(Exec::class) {
	workingDir(workspace)
	environment("RUSTC_BOOTSTRAP", "1")
	environment("AWS_LC_SYS_PREBUILT_NASM", "1")
	commandLine("cargo", "build", "--locked", "--release", "-p", "wings-desktop-core")
}

val desktopResources = layout.buildDirectory.dir("nativeResources")
val stageDesktopCore by tasks.registering(Sync::class) {
	dependsOn(buildDesktopCore)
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

tasks.withType<AbstractJPackageTask>().configureEach {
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
			val wingsVersion = providers.gradleProperty("wingsVersion").get()
			packageVersion = wingsVersion
			// Compose requires a positive major for DMG. Keep the mapping monotonic across releases.
			macOS.packageVersion = "${wingsVersion.substringBefore('.').toInt() + 1}.${wingsVersion.substringAfter('.')}"
			macOS.bundleID = "rs.wings.desktop"
			macOS.iconFile.set(project.file("icons/wings.icns"))
			linux.packageName = "wings"
			linux.iconFile.set(rootProject.file("app/src/main/ic_launcher-playstore.png"))
			windows.iconFile.set(project.file("icons/wings.ico"))
			modules("java.net.http", "java.prefs", "jdk.unsupported")
			appResourcesRootDir.set(stageDesktopCore.map { desktopResources.get() })
		}
	}
}
