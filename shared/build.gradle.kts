plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.android.kmp.library)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.ktlint)
}

kotlin {
	jvmToolchain(25)
	jvm()
	macosArm64()
	linuxX64 {
		binaries.all {
			linkerOpts("--as-needed")
		}
	}
	mingwX64()
	android {
		namespace = "rs.wings.shared"
		compileSdk {
			version =
				release(providers.gradleProperty("wingsCompileSdk").get().toInt()) {
					minorApiLevel = providers.gradleProperty("wingsCompileSdkMinor").get().toInt()
				}
		}
		minSdk = providers.gradleProperty("wingsMinSdk").get().toInt()
		withHostTest {}
	}

	sourceSets {
		commonMain.dependencies {
			api(libs.kotlinx.coroutines.core)
			api(libs.kotlinx.serialization.core)
			implementation(libs.kotlinx.serialization.json)
		}
		commonTest.dependencies {
			implementation(kotlin("test"))
			implementation(libs.kotlinx.coroutines.test)
		}
	}
}
